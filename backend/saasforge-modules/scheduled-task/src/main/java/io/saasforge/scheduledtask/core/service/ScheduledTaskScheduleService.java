package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.ExecutionScope;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.security.TenantIds;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public final class ScheduledTaskScheduleService {

    private static final Logger log = LoggerFactory.getLogger(ScheduledTaskScheduleService.class);

    private final ScheduledTaskScheduleRepository schedules;
    private final ScheduledTaskDefinitionRepository definitions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final ScheduledTaskHandlerRegistry handlers;
    private final ScheduledTaskDefaults defaults;
    private final HttpEndpointProfileRepository httpProfiles;

    public ScheduledTaskScheduleService(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this(schedules, definitions, idSupplier, clock, null);
    }

    public ScheduledTaskScheduleService(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions,
            Supplier<Long> idSupplier,
            Clock clock,
            ScheduledTaskHandlerRegistry handlers
    ) {
        this(schedules, definitions, idSupplier, clock, handlers, ScheduledTaskDefaults.standard());
    }

    public ScheduledTaskScheduleService(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions,
            Supplier<Long> idSupplier,
            Clock clock,
            ScheduledTaskHandlerRegistry handlers,
            ScheduledTaskDefaults defaults
    ) {
        this(schedules, definitions, idSupplier, clock, handlers, defaults, null);
    }

    public ScheduledTaskScheduleService(ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions, Supplier<Long> idSupplier, Clock clock,
            ScheduledTaskHandlerRegistry handlers, ScheduledTaskDefaults defaults, HttpEndpointProfileRepository httpProfiles) {
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.handlers = handlers;
        this.defaults = Objects.requireNonNull(defaults, "defaults must not be null");
        this.httpProfiles = httpProfiles;
    }

    public ScheduledTaskSchedule createSchedule(CreateScheduledTaskScheduleCommand command) {
        ScheduledTaskDefinition definition = (command.executionScope() == ExecutionScope.PLATFORM
                ? definitions.findByIdForPlatformExecution(command.definitionId())
                : definitions.findVisibleById(command.sourceAppId(), command.definitionId()))
                .orElseThrow(() -> new ScheduledTaskNotFoundException("SCHEDULED_TASK_DEFINITION_NOT_FOUND"));
        validateExecutionScope(definition, command.executionScope());
        if (definition.status() != ScheduledTaskDefinitionStatus.ACTIVE) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFINITION_INACTIVE");
        }
        if (!definition.allowTenantSchedule()
                && !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(command.tenantId())) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_TENANT_SCHEDULE_NOT_ALLOWED");
        }
        validateHttpProfile(definition, command.sourceAppId(), command.tenantId(), command.payload(), null);
        if (schedules.findByCode(command.tenantId(), command.scheduleCode()).isPresent()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_SCHEDULE_CODE_EXISTS");
        }
        ScheduledTaskSchedule schedule = ScheduledTaskSchedule.create(
                idSupplier.get(),
                command.tenantId(),
                command.sourceAppId(),
                command.definitionId(),
                command.scheduleCode(),
                command.scheduleName(),
                schedulerTypeOrDefault(command.schedulerType()),
                command.executionMode(),
                command.scheduleType(),
                command.cronExpression(),
                command.fixedDelay(),
                command.timezone(),
                command.payload(),
                command.clusterPolicy(),
                command.concurrencyPolicy(),
                command.misfirePolicy(),
                command.maxAttempts(),
                command.timeout(),
                clock.instant(),
                command.executionScope()
        );
        schedules.insert(schedule);
        log.info(
                "scheduledTaskScheduleCreated tenantId={} sourceAppId={} scheduleId={} definitionId={} executionMode={} scheduleType={} clusterPolicy={} status={} traceId={}",
                schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                schedule.definitionId(),
                schedule.executionMode(),
                schedule.scheduleType(),
                schedule.clusterPolicy(),
                schedule.status(),
                TraceContext.currentTraceId()
        );
        return schedule;
    }

    public ScheduledTaskSchedule updateSchedule(UpdateScheduledTaskScheduleCommand command) {
        ScheduledTaskSchedule schedule = get(command.tenantId(), command.scheduleId());
        ScheduledTaskDefinition definition = (schedule.executionScope() == ExecutionScope.PLATFORM
                ? definitions.findByIdForPlatformExecution(schedule.definitionId())
                : definitions.findVisibleById(schedule.sourceAppId(), schedule.definitionId()))
                .orElseThrow(() -> new ScheduledTaskNotFoundException("SCHEDULED_TASK_DEFINITION_NOT_FOUND"));
        validateHttpProfile(definition, schedule.sourceAppId(), schedule.tenantId(), command.payload(), schedule.payload());
        long expectedVersionNo = schedule.versionNo();
        schedule.updateDetails(
                command.scheduleName(),
                schedulerTypeOrCurrent(command.schedulerType(), schedule.schedulerType()),
                command.executionMode(),
                command.scheduleType(),
                command.cronExpression(),
                command.fixedDelay(),
                command.timezone(),
                command.payload(),
                command.clusterPolicy(),
                command.concurrencyPolicy(),
                command.misfirePolicy(),
                command.maxAttempts(),
                command.timeout(),
                clock.instant()
        );
        update(schedule, expectedVersionNo);
        log.info(
                "scheduledTaskScheduleUpdated tenantId={} sourceAppId={} scheduleId={} definitionId={} executionMode={} scheduleType={} clusterPolicy={} status={} traceId={}",
                schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                schedule.definitionId(),
                schedule.executionMode(),
                schedule.scheduleType(),
                schedule.clusterPolicy(),
                schedule.status(),
                TraceContext.currentTraceId()
        );
        return schedule;
    }

    public ScheduledTaskSchedule enable(Long tenantId, Long scheduleId) {
        ScheduledTaskSchedule schedule = get(tenantId, scheduleId);
        long expectedVersionNo = schedule.versionNo();
        schedule.enable(null, clock.instant());
        update(schedule, expectedVersionNo);
        log.info(
                "scheduledTaskScheduleStatusChanged tenantId={} sourceAppId={} scheduleId={} definitionId={} status={} traceId={}",
                schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                schedule.definitionId(),
                schedule.status(),
                TraceContext.currentTraceId()
        );
        return schedule;
    }

    public ScheduledTaskSchedule disable(Long tenantId, Long scheduleId) {
        ScheduledTaskSchedule schedule = get(tenantId, scheduleId);
        long expectedVersionNo = schedule.versionNo();
        schedule.disable(clock.instant());
        update(schedule, expectedVersionNo);
        log.info(
                "scheduledTaskScheduleStatusChanged tenantId={} sourceAppId={} scheduleId={} definitionId={} status={} traceId={}",
                schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                schedule.definitionId(),
                schedule.status(),
                TraceContext.currentTraceId()
        );
        return schedule;
    }

    public ScheduledTaskSchedule get(Long tenantId, Long scheduleId) {
        return schedules.findById(tenantId, scheduleId)
                .orElseThrow(() -> new ScheduledTaskNotFoundException("SCHEDULED_TASK_SCHEDULE_NOT_FOUND"));
    }

    public ScheduledTaskSchedule getVisible(Long tenantId, Long appId, Long scheduleId) {
        Objects.requireNonNull(appId, "appId must not be null");
        ScheduledTaskSchedule schedule = get(tenantId, scheduleId);
        if (schedule.executionScope() == ExecutionScope.APP) {
            if (!appId.equals(schedule.sourceAppId())) {
                throw new ScheduledTaskNotFoundException("SCHEDULED_TASK_SCHEDULE_NOT_FOUND");
            }
        } else if (definitions.findVisibleById(appId, schedule.definitionId())
                .filter(definition -> definition.status() != ScheduledTaskDefinitionStatus.ARCHIVED).isEmpty()) {
            throw new ScheduledTaskNotFoundException("SCHEDULED_TASK_SCHEDULE_NOT_FOUND");
        }
        return schedule;
    }

    private void validateHttpProfile(ScheduledTaskDefinition definition, Long appId, Long tenantId,
            java.util.Map<String, Object> payload, java.util.Map<String, Object> previous) {
        if (definition.taskSource() != ScheduledTaskSource.HTTP_ENDPOINT) return;
        Long id = LongValueContract.positiveString(payload.get("profileId"), "profileId");
        if (httpProfiles == null) throw new ScheduledTaskConflictException("SCHEDULED_TASK_HTTP_PROFILE_UNAVAILABLE");
        var profile = httpProfiles.findById(appId, tenantId, id)
                .filter(value -> appId.equals(value.appId()) && tenantId.equals(value.tenantId()) && id.equals(value.id()))
                .orElseThrow(() -> new ScheduledTaskConflictException("SCHEDULED_TASK_HTTP_PROFILE_NOT_FOUND"));
        boolean changed = previous == null || !id.toString().equals(previous.get("profileId"));
        if (changed && profile.status() != HttpEndpointProfileStatus.ACTIVE) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_HTTP_PROFILE_INACTIVE");
        }
    }

    private void validateExecutionScope(ScheduledTaskDefinition definition, ExecutionScope scope) {
        ScheduledTaskHandler handler = handlers == null || definition.handlerKey() == null
                ? null : handlers.find(definition.handlerKey()).orElse(null);
        ExecutionScope declaredScope = handler == null ? ExecutionScope.APP : handler.executionScope();
        if (scope != declaredScope) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_EXECUTION_SCOPE_MISMATCH");
        }
    }

    public ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query) {
        return schedules.page(query);
    }

    public Optional<ScheduledTaskSchedule> ensureDefaultEnabledSchedule(Long tenantId, ScheduledTaskDefinition definition) {
        return ensureDefaultEnabledSchedule(tenantId, definition, definition.appId(), ExecutionScope.APP);
    }

    public Optional<ScheduledTaskSchedule> ensureDefaultEnabledSchedule(Long tenantId,
            ScheduledTaskDefinition definition, Long sourceAppId) {
        return ensureDefaultEnabledSchedule(tenantId, definition, sourceAppId, ExecutionScope.APP);
    }

    public Optional<ScheduledTaskSchedule> ensureDefaultEnabledSchedule(Long tenantId,
            ScheduledTaskDefinition definition, Long sourceAppId, ExecutionScope executionScope) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(definition, "definition must not be null");
        if (definition.taskSource() != ScheduledTaskSource.CODE_REGISTERED
                || definition.status() != ScheduledTaskDefinitionStatus.ACTIVE) {
            return Optional.empty();
        }
        validateExecutionScope(definition, executionScope);
        executionScope.validate(tenantId, sourceAppId);
        Optional<ScheduledTaskSchedule> existingSchedule = schedules.findByCode(tenantId, definition.taskCode());
        if (existingSchedule.isPresent()) {
            ScheduledTaskSchedule existing = existingSchedule.orElseThrow();
            if (existing.executionScope() == executionScope
                    && (executionScope == ExecutionScope.PLATFORM || definition.isVisibleTo(existing.sourceAppId()))
                    && existing.definitionId().equals(definition.id())) {
                return Optional.empty();
            }
            return Optional.of(repairDefaultScheduleBinding(existing, definition, executionScope));
        }
        ScheduledTaskHandler handler = handlers == null || definition.handlerKey() == null
                ? null
                : handlers.find(definition.handlerKey()).orElse(null);
        int maxAttempts = handler == null ? 3 : handler.defaultMaxAttempts();
        java.time.Duration timeout = handler == null ? java.time.Duration.ofMinutes(10) : handler.defaultTimeout();
        if (maxAttempts < 1) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFAULT_MAX_ATTEMPTS_INVALID");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFAULT_TIMEOUT_INVALID");
        }
        ScheduledTaskSchedule schedule = createSchedule(new CreateScheduledTaskScheduleCommand(
                tenantId,
                sourceAppId,
                definition.id(),
                definition.taskCode(),
                definition.taskName(),
                null,
                definition.defaultExecutionMode(),
                definition.defaultScheduleType(),
                definition.defaultCronExpression(),
                definition.defaultFixedDelay(),
                definition.defaultTimezone(),
                definition.defaultPayload(),
                ScheduledTaskClusterPolicy.SINGLETON,
                io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                handler == null ? io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy.FIRE_ONCE
                        : handler.defaultMisfirePolicy(),
                maxAttempts,
                timeout,
                executionScope
        ));
        return Optional.of(enable(tenantId, schedule.id()));
    }

    private ScheduledTaskSchedule repairDefaultScheduleBinding(
            ScheduledTaskSchedule existing,
            ScheduledTaskDefinition definition,
            ExecutionScope executionScope
    ) {
        ScheduledTaskHandler handler = handlers == null || definition.handlerKey() == null
                ? null
                : handlers.find(definition.handlerKey()).orElse(null);
        int maxAttempts = handler == null ? 3 : handler.defaultMaxAttempts();
        java.time.Duration timeout = handler == null ? java.time.Duration.ofMinutes(10) : handler.defaultTimeout();
        if (maxAttempts < 1) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFAULT_MAX_ATTEMPTS_INVALID");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFAULT_TIMEOUT_INVALID");
        }
        long expectedVersionNo = existing.versionNo();
        ScheduledTaskSchedule repaired = ScheduledTaskSchedule.rehydrate(
                existing.id(),
                existing.tenantId(),
                executionScope == ExecutionScope.PLATFORM ? null
                        : definition.appId() == null ? existing.sourceAppId() : definition.appId(),
                definition.id(),
                definition.taskCode(),
                definition.taskName(),
                schedulerTypeOrDefault(null),
                definition.defaultExecutionMode(),
                definition.defaultScheduleType(),
                definition.defaultCronExpression(),
                definition.defaultFixedDelay(),
                definition.defaultTimezone(),
                definition.defaultPayload(),
                ScheduledTaskClusterPolicy.SINGLETON,
                io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                handler == null ? io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy.FIRE_ONCE
                        : handler.defaultMisfirePolicy(),
                maxAttempts,
                timeout,
                ScheduledTaskScheduleStatus.ENABLED,
                existing.nextTriggerAt(),
                existing.lastTriggerAt(),
                existing.createdAt(),
                clock.instant(),
                expectedVersionNo + 1,
                existing.externalSchedulerJobId(),
                existing.externalSchedulerSyncStatus(),
                existing.externalSchedulerSyncedAt(),
                existing.externalSchedulerError(),
                executionScope
        );
        if (!schedules.updateIfVersionMatches(repaired, expectedVersionNo)) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_SCHEDULE_CONFLICT");
        }
        log.info(
                "scheduledTaskScheduleRebound tenantId={} sourceAppId={} scheduleId={} definitionId={} scheduleCode={} traceId={}",
                repaired.tenantId(),
                repaired.sourceAppId(),
                repaired.id(),
                repaired.definitionId(),
                repaired.scheduleCode(),
                TraceContext.currentTraceId()
        );
        return repaired;
    }

    private void update(ScheduledTaskSchedule schedule, long expectedVersionNo) {
        if (!schedules.updateIfVersionMatches(schedule, expectedVersionNo)) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_SCHEDULE_CONFLICT");
        }
    }

    private ScheduledTaskSchedulerType schedulerTypeOrDefault(ScheduledTaskSchedulerType requested) {
        return requested == null ? defaults.schedulerType() : requested;
    }

    private ScheduledTaskSchedulerType schedulerTypeOrCurrent(
            ScheduledTaskSchedulerType requested,
            ScheduledTaskSchedulerType current
    ) {
        return requested == null ? current : requested;
    }
}
