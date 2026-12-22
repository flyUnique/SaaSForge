package io.saasforge.app.agent.schedule;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class AgentRunScheduledTaskHandler implements ScheduledTaskHandler {

    public static final String HANDLER_KEY = "agent-schedule-dispatch";
    public static final String TASK_CODE = "agent-run";

    private final AgentScheduleBindingRepository bindings;
    private final AgentAliasRepository aliases;
    private final AgentReleaseRepository releases;
    private final AgentPayloadCodec payloads;
    private final AgentCurrentSecurityContextResolver securityContexts;
    private final AgentRunSubmissionService submissions;
    private final AgentThreadRepository threads;
    private final TransactionOperations transactions;
    private final ObjectMapper json;
    private final Clock clock;

    public AgentRunScheduledTaskHandler(
            AgentScheduleBindingRepository bindings,
            AgentAliasRepository aliases,
            AgentReleaseRepository releases,
            AgentPayloadCodec payloads,
            AgentCurrentSecurityContextResolver securityContexts,
            AgentRunSubmissionService submissions,
            AgentThreadRepository threads,
            TransactionOperations transactions,
            ObjectMapper json,
            Clock clock
    ) {
        this.bindings = Objects.requireNonNull(bindings, "bindings must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.payloads = Objects.requireNonNull(payloads, "payloads must not be null");
        this.securityContexts = Objects.requireNonNull(securityContexts, "securityContexts must not be null");
        this.submissions = Objects.requireNonNull(submissions, "submissions must not be null");
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.json = Objects.requireNonNull(json, "json must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public String handlerKey() {
        return HANDLER_KEY;
    }

    @Override
    public ScheduledTaskDefinitionDescriptor definition() {
        return new ScheduledTaskDefinitionDescriptor(
                TASK_CODE,
                "Agent 定时运行",
                ScheduledTaskSource.CODE_REGISTERED,
                HANDLER_KEY,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.CRON,
                "0 0 9 * * ?",
                null,
                "Asia/Shanghai",
                Map.of("agentScheduleBindingId", Map.of("type", "string", "required", true)),
                Map.of(),
                true
        );
    }

    @Override
    public boolean supportsApp(Long appId) {
        return appId != null && appId > 0L;
    }

    @Override
    public boolean autoCreateDefaultSchedule() {
        return false;
    }

    @Override
    public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
        return Set.of(ScheduledTaskExecutionMode.ASYNC_JOB);
    }

    @Override
    public Duration defaultTimeout() {
        return Duration.ofSeconds(30);
    }

    @Override
    public ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext execution) {
        Long bindingId = positiveLong(execution.payload().get("agentScheduleBindingId"));
        AgentRuntimeScope scope = new AgentRuntimeScope(
                execution.schedule().tenantId(), execution.schedule().sourceAppId()
        );
        AgentScheduleBinding binding = bindings.findById(scope, bindingId)
                .orElseThrow(() -> new IllegalStateException("AGENT_SCHEDULE_BINDING_NOT_FOUND"));
        if (!binding.scope().equals(scope) || !binding.scheduleId().equals(execution.schedule().id())) {
            throw new IllegalStateException("AGENT_SCHEDULE_BINDING_MISMATCH");
        }
        SecurityContext current = securityContexts.resolve(binding.identitySnapshot());
        if (!current.appId().equals(scope.sourceAppId()) || !current.tenantId().equals(scope.tenantId())) {
            throw new IllegalStateException("AGENT_SCHEDULE_BINDING_MISMATCH");
        }
        JsonNode input = payloads.decode(
                AgentPayloadContexts.scheduleInput(scope, binding.id()), binding.storedInput()
        );
        String key = "agent-schedule-" + execution.schedule().id() + "-trigger-" + execution.triggerRecordId();
        return transactions.execute(status -> dispatch(execution, binding, current, key, input));
    }

    private ScheduledTaskDirectResult dispatch(ScheduledTaskExecutionContext execution, AgentScheduleBinding binding,
            SecurityContext current, String key, JsonNode input) {
        AgentRuntimeScope scope = binding.scope();
        AgentRunIdentitySnapshot identity = binding.identitySnapshot();
        // A committed trigger owns its original release, even if the alias was later removed or changed.
        var previous = threads.findByCreatorAndIdempotencyKey(scope, identity.principalType(), identity.principalId(), key);
        if (previous.isPresent()) {
            var thread = previous.get();
            if (thread.executionPurpose() != AgentExecutionPurpose.PRODUCTION
                    || !thread.agentDefinitionId().equals(binding.definitionId())
                    || !thread.requestHash().equals(requestHash(binding, thread.agentReleaseId(), input, execution.triggerRecordId()))) {
                throw new IllegalArgumentException("AGENT_SCHEDULE_REQUEST_MISMATCH");
            }
            var receipt = submissions.findThreadReceipt(current, thread.id(), key)
                    .orElseThrow(() -> new IllegalStateException("AGENT_SCHEDULE_RECEIPT_UNAVAILABLE"));
            return result(receipt, thread.agentReleaseId());
        }
        AgentAlias alias = AgentScheduleRoutes.lockActive(aliases, scope, binding.definitionId(), binding.aliasName());
        AgentRelease release = releases.findVisibleById(AgentMetadataLookup.forOwner(alias.scope()), alias.releaseId())
                .filter(row -> row.definitionId().equals(binding.definitionId()) && row.scope().equals(alias.scope()))
                .orElseThrow(() -> new IllegalStateException("AGENT_SCHEDULE_RELEASE_NOT_FOUND"));
        if (release.status() != AgentReleaseStatus.ACTIVE) {
            throw new IllegalStateException("AGENT_SCHEDULE_RELEASE_NOT_ACTIVE");
        }
        Instant now = clock.instant();
        SubmitAgentRunResult submitted = submissions.submit(new SubmitAgentRunCommand(
                scope, null, binding.definitionId(), release.id(), identity.principalType(), identity.principalId(),
                identity.authenticationMethod(), identity.sessionId(), identity.appCode(), identity.appName(),
                identity.appVersion(), identity.traceId(),
                Map.of("source", "AGENT_SCHEDULE", "scheduleId", execution.schedule().id(),
                        "triggerRecordId", execution.triggerRecordId(),
                        "scheduledFireAt", execution.scheduledFireAt().toString()),
                identity.roleDigest(), identity.permissionDigest(), identity.dataScopeDigest(),
                identity.orgContextDigest(), key, requestHash(binding, release.id(), input, execution.triggerRecordId()),
                input, release.content().inputMessageClassification(), "Scheduled Agent run",
                now.plus(release.content().retentionPolicy().messageContent()),
                now.plusMillis(release.content().maxWallClockMillis()), AgentExecutionPurpose.PRODUCTION
        ));
        return result(submitted, release.id());
    }

    private static ScheduledTaskDirectResult result(SubmitAgentRunResult submitted, Long releaseId) {
        return new ScheduledTaskDirectResult(Map.of(
                "agentThreadId", submitted.threadId().toString(),
                "agentRunId", submitted.runId().toString(),
                "agentReleaseId", releaseId.toString()
        ));
    }

    private String requestHash(
            AgentScheduleBinding binding, Long releaseId, JsonNode input, Long triggerRecordId
    ) {
        ObjectNode root = json.createObjectNode();
        root.put("bindingId", binding.id());
        root.put("releaseId", releaseId);
        root.put("triggerRecordId", triggerRecordId);
        root.set("input", input);
        return AgentCanonicalJson.sha256Hex(root);
    }

    private static Long positiveLong(Object value) {
        try {
            long parsed = Long.parseLong(Objects.toString(value, ""));
            if (parsed > 0L) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // Stable error below; never echo the payload.
        }
        throw new IllegalArgumentException("AGENT_SCHEDULE_BINDING_ID_INVALID");
    }
}
