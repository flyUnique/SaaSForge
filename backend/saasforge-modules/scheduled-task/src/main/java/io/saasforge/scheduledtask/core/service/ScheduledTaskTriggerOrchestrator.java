package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public final class ScheduledTaskTriggerOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ScheduledTaskTriggerOrchestrator.class);

    private final ScheduledTaskScheduleRepository schedules;
    private final ScheduledTaskDefinitionRepository definitions;
    private final ScheduledTaskTriggerRecordRepository triggerRecords;
    private final ScheduledTaskHandlerRegistry handlers;
    private final Optional<AsyncJobService> asyncJobService;
    private final Optional<AsyncJobRepository> asyncJobRepository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final org.springframework.transaction.support.TransactionOperations asyncTransactions;

    public ScheduledTaskTriggerOrchestrator(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions,
            ScheduledTaskTriggerRecordRepository triggerRecords,
            ScheduledTaskHandlerRegistry handlers,
            Optional<AsyncJobService> asyncJobService,
            Optional<AsyncJobRepository> asyncJobRepository,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this(schedules, definitions, triggerRecords, handlers, asyncJobService, asyncJobRepository, idSupplier, clock,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction());
    }

    public ScheduledTaskTriggerOrchestrator(ScheduledTaskScheduleRepository schedules, ScheduledTaskDefinitionRepository definitions,
            ScheduledTaskTriggerRecordRepository triggerRecords, ScheduledTaskHandlerRegistry handlers,
            Optional<AsyncJobService> asyncJobService, Optional<AsyncJobRepository> asyncJobRepository,
            Supplier<Long> idSupplier, Clock clock, org.springframework.transaction.support.TransactionOperations asyncTransactions) {
        this.asyncTransactions = Objects.requireNonNull(asyncTransactions);
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.triggerRecords = Objects.requireNonNull(triggerRecords, "triggerRecords must not be null");
        this.handlers = Objects.requireNonNull(handlers, "handlers must not be null");
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.asyncJobRepository = Objects.requireNonNull(asyncJobRepository, "asyncJobRepository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ScheduledTaskTriggerResult trigger(TriggerScheduledTaskCommand command) {
        String traceId = TraceContext.getTraceId().orElseGet(TraceContext::newTraceId);
        return TraceContext.callWithTraceId(traceId, () -> triggerWithTrace(command, traceId));
    }

    private ScheduledTaskTriggerResult triggerWithTrace(TriggerScheduledTaskCommand command, String traceId) {
        ScheduledTaskSchedule schedule = schedules.findById(command.tenantId(), command.scheduleId())
                .orElseThrow(() -> new ScheduledTaskNotFoundException("SCHEDULED_TASK_SCHEDULE_NOT_FOUND"));
        if (schedule.executionScope() != command.executionScope()
                || !Objects.equals(schedule.sourceAppId(), command.sourceAppId())) {
            throw new ScheduledTaskNotFoundException("SCHEDULED_TASK_SCHEDULE_NOT_FOUND");
        }
        validateSystemTrigger(command, schedule);
        ScheduledTaskDefinition definition = (schedule.executionScope() == ExecutionScope.PLATFORM
                ? definitions.findByIdForPlatformExecution(schedule.definitionId())
                : definitions.findVisibleById(schedule.sourceAppId(), schedule.definitionId()))
                .orElseThrow(() -> new ScheduledTaskNotFoundException("SCHEDULED_TASK_DEFINITION_NOT_FOUND"));
        ExecutionScope handlerScope = handlers.find(requireHandlerKey(definition))
                .map(ScheduledTaskHandler::executionScope).orElse(ExecutionScope.APP);
        if (handlerScope != schedule.executionScope()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_EXECUTION_SCOPE_MISMATCH");
        }
        Instant now = clock.instant();
        boolean runningExists = schedule.concurrencyPolicy() == ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING
                && hasActiveRunningTrigger(schedule, now);
        ScheduledTaskTriggerRecord record = ScheduledTaskTriggerRecord.createRunning(
                idSupplier.get(),
                schedule,
                command.schedulerType(),
                command.triggerType(),
                command.scheduledFireAt(),
                now,
                command.nodeId(),
                command.fireInstanceKey(),
                traceId
        );
        ScheduledTaskTriggerRecord inserted = triggerRecords.insertIfAbsent(record)
                .orElseThrow(() -> new ScheduledTaskConflictException("SCHEDULED_TASK_TRIGGER_CONFLICT"));
        if (!inserted.id().equals(record.id())) {
            return TraceContext.callWithTraceId(inserted.traceId(), () -> {
                log.info(
                        "scheduledTaskTriggerReused tenantId={} sourceAppId={} scheduleId={} definitionId={} triggerRecordId={} triggerType={} scheduledFireAt={} traceId={}",
                        schedule.tenantId(),
                        schedule.sourceAppId(),
                        schedule.id(),
                        schedule.definitionId(),
                        inserted.id(),
                        command.triggerType(),
                        command.scheduledFireAt(),
                        inserted.traceId()
                );
                return reusedTriggerResult(inserted);
            });
        }
        markScheduleTriggered(schedule, command.scheduledFireAt(), command.nextFireAt(), now);
        if (runningExists) {
            long expectedVersionNo = record.versionNo();
            record.markSkipped("running trigger exists", now);
            triggerRecords.updateIfVersionMatches(record, expectedVersionNo);
            log.info(
                    "scheduledTaskSkipped tenantId={} sourceAppId={} scheduleId={} definitionId={} triggerRecordId={} triggerType={} scheduledFireAt={} reason={} traceId={}",
                    schedule.tenantId(),
                    schedule.sourceAppId(),
                    schedule.id(),
                    schedule.definitionId(),
                    record.id(),
                    command.triggerType(),
                    command.scheduledFireAt(),
                    "RUNNING_EXISTS",
                    record.traceId()
            );
            return ScheduledTaskTriggerResult.direct(record.id());
        }
        return schedule.executionMode() == ScheduledTaskExecutionMode.ASYNC_JOB
                ? triggerAsync(schedule, definition, record, command.requester())
                : triggerDirect(schedule, definition, record, command);
    }

    private ScheduledTaskTriggerResult triggerAsync(
            ScheduledTaskSchedule schedule,
            ScheduledTaskDefinition definition,
            ScheduledTaskTriggerRecord record,
            ScheduledTaskRequester requester
    ) {
        return asyncTransactions.execute(status -> submitAsync(schedule, definition, record, requester));
    }

    private ScheduledTaskTriggerResult submitAsync(ScheduledTaskSchedule schedule, ScheduledTaskDefinition definition,
            ScheduledTaskTriggerRecord record, ScheduledTaskRequester requester) {
        AsyncJobService service = asyncJobService.orElseThrow(
                () -> new ScheduledTaskConflictException("SCHEDULED_TASK_ASYNC_JOB_UNAVAILABLE"));
        String idempotencyKey = idempotencyKey(schedule, record);
        AsyncJob existing = asyncJobRepository.flatMap(repository -> repository.findByIdempotencyKey(schedule.executionScope(), schedule.tenantId(), schedule.sourceAppId(), idempotencyKey))
                .orElse(null);
        if (existing != null && (existing.executionScope() != schedule.executionScope()
                || !Objects.equals(existing.sourceAppId(), schedule.sourceAppId()))) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_ASYNC_JOB_SCOPE_MISMATCH");
        }
        AsyncJob job = existing == null
                ? service.submit(new SubmitAsyncJobCommand(
                        schedule.tenantId(),
                        schedule.sourceAppId(),
                        requireHandlerKey(definition),
                        "scheduled_task",
                        schedule.id().toString(),
                        asyncPayload(schedule, record),
                        schedule.maxAttempts(),
                        idempotencyKey,
                        definition.taskSource() == io.saasforge.scheduledtask.core.model.ScheduledTaskSource.HTTP_ENDPOINT
                                ? AsyncJobTriggerMode.THREAD : AsyncJobTriggerMode.SCHEDULED,
                        0,
                        schedule.timeout(),
                        null,
                        false,
                        schedule.executionScope()
                ), new AsyncJobRequester(requester.actorType(), requester.actorId()))
                : existing;
        long expectedVersionNo = record.versionNo();
        record.markAsyncJobSubmitted(job.jobId(), clock.instant());
        triggerRecords.updateIfVersionMatches(record, expectedVersionNo);
        log.info(
                "scheduledTaskTriggered tenantId={} sourceAppId={} scheduleId={} definitionId={} triggerRecordId={} executionMode={} asyncJobId={} triggerType={} scheduledFireAt={} traceId={}",
                schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                schedule.definitionId(),
                record.id(),
                schedule.executionMode(),
                job.jobId(),
                record.triggerType(),
                record.scheduledFireAt(),
                record.traceId()
        );
        return ScheduledTaskTriggerResult.async(record.id(), job.jobId());
    }

    private ScheduledTaskTriggerResult triggerDirect(
            ScheduledTaskSchedule schedule,
            ScheduledTaskDefinition definition,
            ScheduledTaskTriggerRecord record,
            TriggerScheduledTaskCommand command
    ) {
        ScheduledTaskHandler handler = handlers.find(requireHandlerKey(definition))
                .orElseThrow(() -> new ScheduledTaskConflictException("SCHEDULED_TASK_HANDLER_NOT_FOUND"));
        if (!handler.supportedExecutionModes().contains(ScheduledTaskExecutionMode.DIRECT)) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DIRECT_UNSUPPORTED");
        }
        try {
            ScheduledTaskDirectResult result = handler.executeDirect(new ScheduledTaskExecutionContext(
                    schedule,
                    record.id(),
                    command.scheduledFireAt(),
                    schedule.payload(),
                    command.requester()
            ));
            long expectedVersionNo = record.versionNo();
            record.markSucceeded(result.summary(), clock.instant());
            triggerRecords.updateIfVersionMatches(record, expectedVersionNo);
            log.info(
                    "scheduledTaskTriggered tenantId={} sourceAppId={} scheduleId={} definitionId={} triggerRecordId={} executionMode={} triggerType={} scheduledFireAt={} status={} traceId={}",
                    schedule.tenantId(),
                    schedule.sourceAppId(),
                    schedule.id(),
                    schedule.definitionId(),
                    record.id(),
                    schedule.executionMode(),
                    record.triggerType(),
                    record.scheduledFireAt(),
                    "SUCCEEDED",
                    record.traceId()
            );
            return ScheduledTaskTriggerResult.direct(record.id());
        } catch (RuntimeException ex) {
            long expectedVersionNo = record.versionNo();
            record.markFailed("SCHEDULED_TASK_DIRECT_FAILED", ex.getMessage(), clock.instant());
            triggerRecords.updateIfVersionMatches(record, expectedVersionNo);
            log.warn(
                    "scheduledTaskTriggered tenantId={} sourceAppId={} scheduleId={} definitionId={} triggerRecordId={} executionMode={} triggerType={} scheduledFireAt={} status=FAILED errorType={} traceId={}",
                    schedule.tenantId(),
                    schedule.sourceAppId(),
                    schedule.id(),
                    schedule.definitionId(),
                    record.id(),
                    schedule.executionMode(),
                    record.triggerType(),
                    record.scheduledFireAt(),
                    ex.getClass().getSimpleName(),
                    record.traceId()
            );
            throw ex;
        }
    }

    private Map<String, Object> asyncPayload(ScheduledTaskSchedule schedule, ScheduledTaskTriggerRecord record) {
        Map<String, Object> payload = new LinkedHashMap<>(schedule.payload());
        payload.put("scheduleId", schedule.id());
        payload.put("triggerRecordId", record.id());
        payload.put("scheduledFireAt", record.scheduledFireAt().toString());
        payload.put("clusterPolicy", schedule.clusterPolicy().name());
        payload.put("nodeId", record.nodeId());
        payload.put("fireInstanceKey", record.fireInstanceKey());
        return Map.copyOf(payload);
    }

    private static String idempotencyKey(ScheduledTaskSchedule schedule, ScheduledTaskTriggerRecord record) {
        if (schedule.clusterPolicy() == ScheduledTaskClusterPolicy.BROADCAST) {
            return "scheduled_task:%s:%s:%s".formatted(
                    schedule.id(),
                    record.scheduledFireAt(),
                    record.fireInstanceKey()
            );
        }
        return "scheduled_task:%s:%s".formatted(schedule.id(), record.scheduledFireAt());
    }

    private static ScheduledTaskTriggerResult reusedTriggerResult(ScheduledTaskTriggerRecord record) {
        if (record.asyncJobId() != null) {
            return ScheduledTaskTriggerResult.async(record.id(), record.asyncJobId());
        }
        return ScheduledTaskTriggerResult.direct(record.id());
    }

    private static String requireHandlerKey(ScheduledTaskDefinition definition) {
        String handlerKey = definition.handlerKey();
        if (handlerKey == null || handlerKey.isBlank()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_HANDLER_KEY_MISSING");
        }
        return handlerKey;
    }

    private static void validateSystemTrigger(
            TriggerScheduledTaskCommand command,
            ScheduledTaskSchedule schedule
    ) {
        if (command.triggerType() == ScheduledTaskTriggerType.MANUAL) {
            return;
        }
        if (schedule.status() != ScheduledTaskScheduleStatus.ENABLED
                || schedule.schedulerType() != command.schedulerType()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_SCHEDULE_NOT_TRIGGERABLE");
        }
    }

    private void markScheduleTriggered(
            ScheduledTaskSchedule schedule,
            Instant scheduledFireAt,
            Instant nextFireAt,
            Instant now
    ) {
        long expectedVersionNo = schedule.versionNo();
        schedule.markTriggered(scheduledFireAt, nextFireAt, now);
        schedules.updateIfVersionMatches(schedule, expectedVersionNo);
    }

    private boolean hasActiveRunningTrigger(ScheduledTaskSchedule schedule, Instant now) {
        boolean runningExists = false;
        for (ScheduledTaskTriggerRecord record : triggerRecords.findRunningByScheduleId(schedule.tenantId(), schedule.id())) {
            if (isTimedOut(record, schedule, now)) {
                long expectedVersionNo = record.versionNo();
                record.markFailed(
                        "SCHEDULED_TASK_TRIGGER_TIMEOUT",
                        "scheduled task trigger exceeded timeout",
                        Map.of("timeoutSeconds", schedule.timeout().toSeconds()),
                        now
                );
                if (!triggerRecords.updateIfVersionMatches(record, expectedVersionNo)) {
                    runningExists = true;
                }
            } else {
                runningExists = true;
            }
        }
        return runningExists;
    }

    private static boolean isTimedOut(ScheduledTaskTriggerRecord record, ScheduledTaskSchedule schedule, Instant now) {
        return schedule.timeout() != null
                && !record.actualFireAt().plus(schedule.timeout()).isAfter(now);
    }
}
