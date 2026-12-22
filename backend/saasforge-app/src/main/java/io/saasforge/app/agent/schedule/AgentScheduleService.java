package io.saasforge.app.agent.schedule;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.service.CreateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class AgentScheduleService {

    public record CreateCommand(
            Long definitionId,
            String name,
            String aliasName,
            String cronExpression,
            String timezone,
            JsonNode input,
            boolean enabled
    ) {
        public CreateCommand {
            Objects.requireNonNull(input, "input must not be null");
        }
    }

    public record View(AgentScheduleBinding binding, ScheduledTaskSchedule schedule) {}

    private final AgentScheduleBindingRepository bindings;
    private final AgentAliasRepository aliases;
    private final ScheduledTaskDefinitionService definitions;
    private final ScheduledTaskDefinitionRepository definitionRows;
    private final ScheduledTaskScheduleService schedules;
    private final AgentPayloadCodec payloads;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final ObjectMapper json;
    private final AgentRunIdentitySnapshotFactory identities = new AgentRunIdentitySnapshotFactory();

    public AgentScheduleService(
            AgentScheduleBindingRepository bindings,
            AgentAliasRepository aliases,
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskDefinitionRepository definitionRows,
            ScheduledTaskScheduleService schedules,
            AgentPayloadCodec payloads,
            TransactionOperations transactions,
            Supplier<Long> ids,
            Clock clock,
            ObjectMapper json
    ) {
        this.bindings = Objects.requireNonNull(bindings, "bindings must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.definitionRows = Objects.requireNonNull(definitionRows, "definitionRows must not be null");
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.payloads = Objects.requireNonNull(payloads, "payloads must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.ids = Objects.requireNonNull(ids, "ids must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.json = Objects.requireNonNull(json, "json must not be null");
    }

    public View create(SecurityContext context, CreateCommand command) {
        requireSysUserBearer(context);
        return transactions.execute(status -> createInTransaction(context, command));
    }

    public List<View> list(SecurityContext context, Long definitionId) {
        AgentRuntimeScope scope = scope(context);
        return bindings.listByDefinition(scope, positive(definitionId, "definitionId")).stream()
                .map(binding -> new View(binding, schedules.get(context.tenantId(), binding.scheduleId())))
                .toList();
    }

    public View setEnabled(SecurityContext context, Long definitionId, Long bindingId, boolean enabled) {
        return transactions.execute(status -> {
            AgentScheduleBinding binding = requireBinding(context, definitionId, bindingId);
            if (enabled) {
                AgentScheduleRoutes.lockActive(aliases, scope(context), binding.definitionId(), binding.aliasName());
            }
            ScheduledTaskSchedule schedule = enabled
                    ? schedules.enable(context.tenantId(), binding.scheduleId())
                    : schedules.disable(context.tenantId(), binding.scheduleId());
            return new View(binding, schedule);
        });
    }

    private View createInTransaction(SecurityContext context, CreateCommand command) {
        Long definitionId = positive(command.definitionId(), "definitionId");
        Long bindingId = positive(ids.get(), "bindingId");
        AgentRuntimeScope scope = scope(context);
        String alias = requiredText(command.aliasName(), "aliasName");
        if (command.enabled()) {
            AgentScheduleRoutes.lockActive(aliases, scope, definitionId, alias);
        }
        definitions.registerGlobalCodeDefinitions();
        ScheduledTaskDefinition taskDefinition = definitionRows
                .findVisibleByCode(context.appId(), AgentRunScheduledTaskHandler.TASK_CODE)
                .orElseThrow(() -> new IllegalStateException("AGENT_SCHEDULE_DEFINITION_UNAVAILABLE"));
        String name = requiredText(command.name(), "name");
        ScheduledTaskSchedule schedule = schedules.createSchedule(new CreateScheduledTaskScheduleCommand(
                context.tenantId(), context.appId(), taskDefinition.id(),
                "agent-" + definitionId + "-" + bindingId, name, null,
                ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskScheduleType.CRON,
                requiredText(command.cronExpression(), "cronExpression"), null,
                requiredText(command.timezone(), "timezone"),
                Map.of("agentScheduleBindingId", bindingId.toString()), ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3, Duration.ofSeconds(30)
        , io.saasforge.security.ExecutionScope.APP));
        AgentStoredPayload storedInput = payloads.encode(
                AgentPayloadContexts.scheduleInput(scope, bindingId), command.input()
        );
        Instant now = clock.instant();
        PrincipalType actorType = context.actor().actorType();
        Long actorId = context.actor().actorId();
        AgentScheduleBinding binding = new AgentScheduleBinding(
                bindingId, scope, schedule.id(), definitionId, alias, storedInput,
                safeSummary(command.input()), identities.snapshot(context), actorType, actorId,
                actorType, actorId, now, now, 0L
        );
        bindings.insert(binding);
        if (command.enabled()) {
            schedule = schedules.enable(context.tenantId(), schedule.id());
        }
        return new View(binding, schedule);
    }

    private AgentScheduleBinding requireBinding(SecurityContext context, Long definitionId, Long bindingId) {
        AgentScheduleBinding binding = bindings.findById(scope(context), positive(bindingId, "bindingId"))
                .orElseThrow(() -> new IllegalStateException("AGENT_SCHEDULE_BINDING_NOT_FOUND"));
        if (!binding.definitionId().equals(positive(definitionId, "definitionId"))) {
            throw new IllegalStateException("AGENT_SCHEDULE_BINDING_NOT_FOUND");
        }
        return binding;
    }

    private JsonNode safeSummary(JsonNode input) {
        return json.createObjectNode()
                .put("kind", input.isObject() ? "OBJECT" : input.getNodeType().name())
                .put("bytes", input.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
    }

    private static AgentRuntimeScope scope(SecurityContext context) {
        return new AgentRuntimeScope(context.tenantId(), context.appId());
    }

    private static void requireSysUserBearer(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || context.authMethod() != AuthenticationMethod.BEARER
                || context.sessionId() == null) {
            throw new IllegalArgumentException("AGENT_SCHEDULE_IDENTITY_UNSUPPORTED");
        }
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String requiredText(String value, String field) {
        String text = Objects.requireNonNull(value, field + " must not be null").trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return text;
    }
}
