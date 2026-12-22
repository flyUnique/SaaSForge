package io.saasforge.scheduledtask.core.service;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.scheduledtask.adapter.asynctask.ScheduledTaskAsyncJobHook;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScheduledTaskTriggerOrchestratorTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T02:00:00Z"), ZoneOffset.UTC);
    private static final String HTTP_TRACE_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @Test
    void triggerRejectsScheduleOutsideSourceAppContext() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        ScheduledTaskSchedule schedule = directSchedule(101L, 2L, 1L, 201L, ScheduledTaskConcurrencyPolicy.ALLOW);
        schedules.insert(schedule);
        definitions.insert(ScheduledTaskDefinition.create(201L, 1L, descriptor("cleanup-handler"), CLOCK.instant()));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of(new DirectHandler("cleanup-handler"))),
                Optional.empty(),
                Optional.empty(),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        assertThatThrownBy(() -> orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                99L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP))).isInstanceOf(ScheduledTaskNotFoundException.class)
                .satisfies(ex -> assertThat(((ScheduledTaskNotFoundException) ex).errorCode())
                        .isEqualTo("SCHEDULED_TASK_SCHEDULE_NOT_FOUND"));
        assertThat(triggerRecords.records()).isEmpty();
    }

    @Test
    void triggerAsyncJobSubmitsJobAndLinksTriggerRecord() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
        schedules.insert(asyncSchedule(101L, 2L, 1L, 201L));
        definitions.insert(ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor("cleanup-handler", ScheduledTaskExecutionMode.ASYNC_JOB),
                CLOCK.instant()
        ));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(
                asyncJobs,
                new AtomicLong(900)::incrementAndGet,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )),
                Optional.of(asyncJobs),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        ScheduledTaskTriggerResult result = orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP));

        assertThat(result.triggerRecordId()).isEqualTo(501L);
        assertThat(result.asyncJobId()).contains(901L);
        ScheduledTaskTriggerRecord record = triggerRecords.findById(2L, 501L).orElseThrow();
        assertThat(record.status()).isEqualTo(ScheduledTaskTriggerStatus.RUNNING);
        assertThat(record.asyncJobId()).isEqualTo(901L);
        assertThat(record.resultSummary()).containsEntry("asyncJobId", 901L);
        assertThat(record.finishedAt()).isNull();
        AsyncJob job = asyncJobs.findById(2L, 901L).orElseThrow();
        assertThat(job.sourceAppId()).isEqualTo(1L);
        assertThat(job.jobType()).isEqualTo("cleanup-handler");
        assertThat(job.bizType()).isEqualTo("scheduled_task");
        assertThat(job.bizId()).isEqualTo("101");
        assertThat(job.idempotencyKey()).isEqualTo("scheduled_task:101:2026-07-22T02:00:00Z");
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.SCHEDULED);
        assertThat(job.maxAttempts()).isEqualTo(3);
        assertThat(job.payload()).containsEntry("retentionDays", 30);
        assertThat(job.payload()).containsEntry("scheduleId", 101L);
        assertThat(job.payload()).containsEntry("triggerRecordId", 501L);
        assertThat(job.payload()).containsEntry("scheduledFireAt", "2026-07-22T02:00:00Z");
        assertThat(job.payload()).containsEntry("clusterPolicy", "SINGLETON");
        assertThat(job.payload()).containsEntry("nodeId", "test-node");
        assertThat(job.payload()).containsEntry("fireInstanceKey", "test-fire");
        assertThat(record.traceId()).isNotBlank();
        assertThat(job.traceId()).isEqualTo(record.traceId());
        assertThat(TraceContext.getTraceId()).isEmpty();
    }

    @Test
    void httpCallbackImmediatelyDispatchesOnlyAfterItsBindingIsCommitted() {
        var schedules = new InMemoryScheduleRepository();
        var definitions = new InMemoryDefinitionRepository();
        var records = new InMemoryTriggerRecordRepository();
        var jobs = new InMemoryAsyncJobRepository();
        schedules.insert(asyncSchedule(101L,2L,1L,201L));
        definitions.insert(ScheduledTaskDefinition.create(201L,1L,new ScheduledTaskDefinitionDescriptor(
                "http-test","HTTP test",ScheduledTaskSource.HTTP_ENDPOINT,"scheduled-http-callback",ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,null,Duration.ofHours(1),"UTC",Map.of(),Map.of(),true),CLOCK.instant()));
        var triggered = new ArrayList<Long>();
        var delegate = new io.saasforge.asynctask.port.AsyncJobTrigger() {
            public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            public void trigger(AsyncJob job) {
                assertThat(records.findById(2L,501L).orElseThrow().asyncJobId()).isEqualTo(job.jobId());
                triggered.add(job.jobId());
            }
        };
        var manager = new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
            protected Object doGetTransaction() { return new Object(); }
            protected void doBegin(Object transaction,org.springframework.transaction.TransactionDefinition definition) { }
            protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { }
            protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
        };
        var orchestrator = new ScheduledTaskTriggerOrchestrator(schedules,definitions,records,new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(jobs,new AtomicLong(900)::incrementAndGet,CLOCK,
                        new io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger(delegate))),
                Optional.of(jobs),new AtomicLong(500)::incrementAndGet,CLOCK,new org.springframework.transaction.support.TransactionTemplate(manager));
        var result = orchestrator.trigger(new TriggerScheduledTaskCommand(2L,1L,101L,ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,CLOCK.instant(),null,"node","manual",ScheduledTaskRequester.system(),io.saasforge.security.ExecutionScope.APP));
        assertThat(result.asyncJobId()).contains(901L);
        assertThat(triggered).containsExactly(901L);
    }

    @Test
    void globalDefinitionSubmitsJobUsingPlansNonDefaultSourceApp() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
        schedules.insert(asyncSchedule(101L, 2L, 9002L, 201L));
        definitions.insert(ScheduledTaskDefinition.createGlobal(
                201L,
                descriptor("cleanup-handler", ScheduledTaskExecutionMode.ASYNC_JOB),
                CLOCK.instant()
        ));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(
                asyncJobs,
                new AtomicLong(900)::incrementAndGet,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )),
                Optional.of(asyncJobs),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        ScheduledTaskTriggerResult result = orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                9002L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP));

        assertThat(result.triggerRecordId()).isEqualTo(501L);
        assertThat(result.asyncJobId()).contains(901L);
        ScheduledTaskTriggerRecord record = triggerRecords.findById(2L, 501L).orElseThrow();
        assertThat(record.status()).isEqualTo(ScheduledTaskTriggerStatus.RUNNING);
        assertThat(record.asyncJobId()).isEqualTo(901L);
        assertThat(record.resultSummary()).containsEntry("asyncJobId", 901L);
        assertThat(record.finishedAt()).isNull();
        AsyncJob job = asyncJobs.findById(2L, 901L).orElseThrow();
        assertThat(job.sourceAppId()).isEqualTo(9002L);
        assertThat(record.sourceAppId()).isEqualTo(9002L);
        assertThat(job.jobType()).isEqualTo("cleanup-handler");
        assertThat(job.bizType()).isEqualTo("scheduled_task");
        assertThat(job.bizId()).isEqualTo("101");
        assertThat(job.idempotencyKey()).isEqualTo("scheduled_task:101:2026-07-22T02:00:00Z");
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.SCHEDULED);
        assertThat(job.maxAttempts()).isEqualTo(3);
        assertThat(job.payload()).containsEntry("retentionDays", 30);
        assertThat(job.payload()).containsEntry("scheduleId", 101L);
        assertThat(job.payload()).containsEntry("triggerRecordId", 501L);
        assertThat(job.payload()).containsEntry("scheduledFireAt", "2026-07-22T02:00:00Z");
        assertThat(job.payload()).containsEntry("clusterPolicy", "SINGLETON");
        assertThat(job.payload()).containsEntry("nodeId", "test-node");
        assertThat(job.payload()).containsEntry("fireInstanceKey", "test-fire");
        assertThat(record.traceId()).isNotBlank();
        assertThat(job.traceId()).isEqualTo(record.traceId());
        assertThat(TraceContext.getTraceId()).isEmpty();
    }

    @Test
    void triggerReusesCurrentTraceAndRestoresItForDirectHandler() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        AtomicReference<String> handlerTraceId = new AtomicReference<>();
        schedules.insert(directSchedule(101L, 2L, 1L, 201L, ScheduledTaskConcurrencyPolicy.ALLOW));
        definitions.insert(ScheduledTaskDefinition.create(201L, 1L, descriptor("cleanup-handler"), CLOCK.instant()));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of(new DirectHandler("cleanup-handler", handlerTraceId))),
                Optional.empty(),
                Optional.empty(),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );
        TraceContext.setTraceId(HTTP_TRACE_ID);

        ScheduledTaskTriggerResult result = orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP));

        ScheduledTaskTriggerRecord record = triggerRecords.findById(2L, result.triggerRecordId()).orElseThrow();
        assertThat(record.traceId()).isEqualTo(HTTP_TRACE_ID);
        assertThat(handlerTraceId.get()).isEqualTo(HTTP_TRACE_ID);
        assertThat(TraceContext.currentTraceId()).isEqualTo(HTTP_TRACE_ID);
    }

    @Test
    void broadcastAsyncJobUsesNodeScopedIdempotencyKey() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
        schedules.insert(asyncSchedule(101L, 2L, 1L, 201L, ScheduledTaskClusterPolicy.BROADCAST));
        definitions.insert(ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor("cleanup-handler", ScheduledTaskExecutionMode.ASYNC_JOB),
                CLOCK.instant()
        ));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(
                asyncJobs,
                new AtomicLong(900)::incrementAndGet,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )),
                Optional.of(asyncJobs),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        ScheduledTaskTriggerResult result = orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "admin-node-1",
                "admin-node-1",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP));

        ScheduledTaskTriggerRecord record = triggerRecords.findById(2L, result.triggerRecordId()).orElseThrow();
        AsyncJob job = asyncJobs.findById(2L, result.asyncJobId().orElseThrow()).orElseThrow();
        assertThat(record.nodeId()).isEqualTo("admin-node-1");
        assertThat(record.fireInstanceKey()).isEqualTo("admin-node-1");
        assertThat(job.idempotencyKey()).isEqualTo("scheduled_task:101:2026-07-22T02:00:00Z:admin-node-1");
        assertThat(job.payload()).containsEntry("clusterPolicy", "BROADCAST");
        assertThat(job.payload()).containsEntry("nodeId", "admin-node-1");
        assertThat(job.payload()).containsEntry("fireInstanceKey", "admin-node-1");
    }

    @Test
    void scheduledTriggerRejectsScheduleThatWasDisabledAfterSchedulerCallbackRead() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
        ScheduledTaskSchedule schedule = asyncSchedule(101L, 2L, 1L, 201L);
        schedule.disable(CLOCK.instant());
        schedules.insert(schedule);
        definitions.insert(ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor("cleanup-handler", ScheduledTaskExecutionMode.ASYNC_JOB),
                CLOCK.instant()
        ));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(
                asyncJobs,
                new AtomicLong(900)::incrementAndGet,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )),
                Optional.of(asyncJobs),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        assertThatThrownBy(() -> orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP))).isInstanceOf(ScheduledTaskConflictException.class)
                .satisfies(ex -> assertThat(((ScheduledTaskConflictException) ex).errorCode())
                        .isEqualTo("SCHEDULED_TASK_SCHEDULE_NOT_TRIGGERABLE"));
        assertThat(triggerRecords.records()).isEmpty();
        assertThat(asyncJobs.jobs()).isEmpty();
    }

    @Test
    void scheduledTriggerRejectsScheduleMovedToAnotherSchedulerAfterCallbackRead() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
        schedules.insert(asyncSchedule(101L, 2L, 1L, 201L));
        definitions.insert(ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor("cleanup-handler", ScheduledTaskExecutionMode.ASYNC_JOB),
                CLOCK.instant()
        ));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(
                asyncJobs,
                new AtomicLong(900)::incrementAndGet,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )),
                Optional.of(asyncJobs),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        assertThatThrownBy(() -> orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.XXL_JOB,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP))).isInstanceOf(ScheduledTaskConflictException.class)
                .satisfies(ex -> assertThat(((ScheduledTaskConflictException) ex).errorCode())
                        .isEqualTo("SCHEDULED_TASK_SCHEDULE_NOT_TRIGGERABLE"));
        assertThat(triggerRecords.records()).isEmpty();
        assertThat(asyncJobs.jobs()).isEmpty();
    }

    @Test
    void duplicateFireIdentityReusesExistingTriggerRecordAndAsyncJob() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
        schedules.insert(asyncSchedule(101L, 2L, 1L, 201L));
        definitions.insert(ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor("cleanup-handler", ScheduledTaskExecutionMode.ASYNC_JOB),
                CLOCK.instant()
        ));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of()),
                Optional.of(new AsyncJobService(
                asyncJobs,
                new AtomicLong(900)::incrementAndGet,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )),
                Optional.of(asyncJobs),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );
        TriggerScheduledTaskCommand first = new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "admin-node-1",
                "SINGLETON",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP);
        TriggerScheduledTaskCommand duplicate = new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                null,
                "admin-node-2",
                "SINGLETON",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP);

        ScheduledTaskTriggerResult firstResult = orchestrator.trigger(first);
        ScheduledTaskTriggerResult duplicateResult = orchestrator.trigger(duplicate);

        assertThat(duplicateResult.triggerRecordId()).isEqualTo(firstResult.triggerRecordId());
        assertThat(duplicateResult.asyncJobId()).isEqualTo(firstResult.asyncJobId());
        assertThat(triggerRecords.records()).hasSize(1);
        assertThat(asyncJobs.jobs()).hasSize(1);
        ScheduledTaskTriggerRecord record = triggerRecords.findById(2L, firstResult.triggerRecordId()).orElseThrow();
        assertThat(record.nodeId()).isEqualTo("admin-node-1");
        assertThat(record.fireInstanceKey()).isEqualTo("SINGLETON");
    }

    @Test
    void triggerExpiresTimedOutRunningRecordBeforeConcurrencyCheck() {
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        ScheduledTaskSchedule schedule = directSchedule(101L, 2L, 1L, 201L, ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING);
        schedules.insert(schedule);
        definitions.insert(ScheduledTaskDefinition.create(201L, 1L, descriptor("cleanup-handler"), CLOCK.instant()));
        ScheduledTaskTriggerRecord stale = ScheduledTaskTriggerRecord.createRunning(401L,
                schedule,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.FIXED_DELAY,
                CLOCK.instant().minus(Duration.ofMinutes(6)),
                CLOCK.instant().minus(Duration.ofMinutes(6)),
                "test-node",
                "test-fire",
                "test-trace");
        triggerRecords.insert(stale);
        schedules.runningTriggerExists = true;
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                new ScheduledTaskHandlerRegistry(List.of(new DirectHandler("cleanup-handler"))),
                Optional.empty(),
                Optional.empty(),
                new AtomicLong(500)::incrementAndGet,
                CLOCK
        );

        ScheduledTaskTriggerResult result = orchestrator.trigger(new TriggerScheduledTaskCommand(2L,
                1L,
                101L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.FIXED_DELAY,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP));

        ScheduledTaskTriggerRecord expired = triggerRecords.findById(2L, 401L).orElseThrow();
        assertThat(expired.status()).isEqualTo(ScheduledTaskTriggerStatus.FAILED);
        assertThat(expired.errorCode()).isEqualTo("SCHEDULED_TASK_TRIGGER_TIMEOUT");
        assertThat(expired.finishedAt()).isEqualTo(CLOCK.instant());
        ScheduledTaskTriggerRecord current = triggerRecords.findById(2L, result.triggerRecordId()).orElseThrow();
        assertThat(current.status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
        assertThat(current.resultSummary()).containsEntry("ok", true);
    }

    @Test
    void asyncJobHookMarksLinkedRunningTriggerRecordsTerminal() {
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        ScheduledTaskSchedule schedule = asyncSchedule(101L, 2L, 1L, 201L);
        ScheduledTaskTriggerRecord record = ScheduledTaskTriggerRecord.createRunning(501L,
                schedule,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                CLOCK.instant(),
                "test-node",
                "test-fire",
                "test-trace");
        record.markAsyncJobSubmitted(901L, CLOCK.instant());
        triggerRecords.insert(record);
        ScheduledTaskAsyncJobHook hook = new ScheduledTaskAsyncJobHook(triggerRecords, CLOCK);

        hook.onSucceeded(terminalJob(AsyncJobStatus.SUCCEEDED, Map.of("deletedCount", 7), null));

        ScheduledTaskTriggerRecord completed = triggerRecords.findById(2L, 501L).orElseThrow();
        assertThat(completed.status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
        assertThat(completed.asyncJobId()).isEqualTo(901L);
        assertThat(completed.resultSummary()).containsEntry("deletedCount", 7);
        assertThat(completed.finishedAt()).isEqualTo(CLOCK.instant().plusSeconds(10));
    }

    @Test
    void asyncJobHookMarksAllRunningRecordsForReusedAsyncJobFailed() {
        InMemoryTriggerRecordRepository triggerRecords = new InMemoryTriggerRecordRepository();
        ScheduledTaskSchedule schedule = asyncSchedule(101L, 2L, 1L, 201L);
        ScheduledTaskTriggerRecord first = ScheduledTaskTriggerRecord.createRunning(501L,
                schedule,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                CLOCK.instant(),
                "test-node",
                "test-fire",
                "test-trace");
        first.markAsyncJobSubmitted(901L, CLOCK.instant());
        ScheduledTaskTriggerRecord second = ScheduledTaskTriggerRecord.createRunning(502L,
                schedule,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.CRON,
                CLOCK.instant(),
                CLOCK.instant(),
                "test-node",
                "test-fire",
                "test-trace");
        second.markAsyncJobSubmitted(901L, CLOCK.instant());
        triggerRecords.insert(first);
        triggerRecords.insert(second);
        ScheduledTaskAsyncJobHook hook = new ScheduledTaskAsyncJobHook(triggerRecords, CLOCK);

        hook.onFailed(terminalJob(AsyncJobStatus.FAILED, Map.of(), "boom"));

        assertThat(triggerRecords.findById(2L, 501L).orElseThrow().status())
                .isEqualTo(ScheduledTaskTriggerStatus.FAILED);
        assertThat(triggerRecords.findById(2L, 502L).orElseThrow().status())
                .isEqualTo(ScheduledTaskTriggerStatus.FAILED);
        assertThat(triggerRecords.findById(2L, 501L).orElseThrow().errorMessage()).isEqualTo("boom");
    }

    private static ScheduledTaskSchedule directSchedule(
            Long scheduleId,
            Long tenantId,
            Long sourceAppId,
            Long definitionId,
            ScheduledTaskConcurrencyPolicy concurrencyPolicy
    ) {
        return ScheduledTaskSchedule.rehydrate(
                scheduleId,
                tenantId,
                sourceAppId,
                definitionId,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofHours(1),
                "UTC",
                Map.of("retentionDays", 30),
                ScheduledTaskClusterPolicy.SINGLETON,
                concurrencyPolicy,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1,
                Duration.ofMinutes(5),
                ScheduledTaskScheduleStatus.ENABLED,
                CLOCK.instant().plus(Duration.ofHours(1)),
                null,
                CLOCK.instant().minusSeconds(60),
                CLOCK.instant().minusSeconds(60),
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }

    private static ScheduledTaskSchedule asyncSchedule(
            Long scheduleId,
            Long tenantId,
            Long sourceAppId,
            Long definitionId
    ) {
        return asyncSchedule(scheduleId, tenantId, sourceAppId, definitionId, ScheduledTaskClusterPolicy.SINGLETON);
    }

    private static ScheduledTaskSchedule asyncSchedule(
            Long scheduleId,
            Long tenantId,
            Long sourceAppId,
            Long definitionId,
            ScheduledTaskClusterPolicy clusterPolicy
    ) {
        return ScheduledTaskSchedule.rehydrate(
                scheduleId,
                tenantId,
                sourceAppId,
                definitionId,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofHours(1),
                "UTC",
                Map.of("retentionDays", 30),
                clusterPolicy,
                ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(5),
                ScheduledTaskScheduleStatus.ENABLED,
                CLOCK.instant().plus(Duration.ofHours(1)),
                null,
                CLOCK.instant().minusSeconds(60),
                CLOCK.instant().minusSeconds(60),
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }

    private static ScheduledTaskDefinitionDescriptor descriptor(String handlerKey) {
        return descriptor(handlerKey, ScheduledTaskExecutionMode.DIRECT);
    }

    private static ScheduledTaskDefinitionDescriptor descriptor(
            String handlerKey,
            ScheduledTaskExecutionMode executionMode
    ) {
        return new ScheduledTaskDefinitionDescriptor(
                "cleanup",
                "Cleanup",
                ScheduledTaskSource.CODE_REGISTERED,
                handlerKey,
                executionMode,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofHours(1),
                "UTC",
                Map.of(),
                Map.of(),
                true
        );
    }

    private static AsyncJob terminalJob(
            AsyncJobStatus status,
            Map<String, Object> resultPayload,
            String lastError
    ) {
        return AsyncJob.rehydrate(
                2L,
                1L,
                901L,
                AsyncJobRequester.system(),
                "cleanup-handler",
                "scheduled_task",
                "101",
                Map.of(),
                3,
                "scheduled_task:101:2026-07-22T02:00:00Z",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                "trace-1",
                CLOCK.instant().minusSeconds(30),
                List.of(),
                status,
                1,
                status == AsyncJobStatus.SUCCEEDED ? 100 : 0,
                "",
                resultPayload,
                lastError,
                CLOCK.instant(),
                CLOCK.instant().minusSeconds(10),
                CLOCK.instant().plusSeconds(10),
                CLOCK.instant().plusSeconds(10),
                3
        );
    }

    private record DirectHandler(String handlerKey, AtomicReference<String> observedTraceId)
            implements ScheduledTaskHandler {

        private DirectHandler(String handlerKey) {
            this(handlerKey, null);
        }

        @Override
        public ScheduledTaskDefinitionDescriptor definition() {
            return descriptor(handlerKey);
        }

        @Override
        public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
            return Set.of(ScheduledTaskExecutionMode.DIRECT);
        }

        @Override
        public ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext context) {
            if (observedTraceId != null) {
                observedTraceId.set(TraceContext.currentTraceId());
            }
            return new ScheduledTaskDirectResult(Map.of("ok", true));
        }
    }

    private static final class InMemoryDefinitionRepository implements ScheduledTaskDefinitionRepository {
        @Override
        public Optional<ScheduledTaskDefinition> findByIdForPlatformExecution(Long id) {
            return Optional.ofNullable(definitions.get(id));
        }

        @Override
        public Optional<ScheduledTaskDefinition> findGlobalById(Long id) {
            return Optional.ofNullable(definitions.get(id)).filter(d -> d.appId() == null);
        }

        @Override
        public Optional<ScheduledTaskDefinition> findGlobalByCode(String code) {
            return definitions.values().stream().filter(d -> d.appId() == null && d.taskCode().equals(code)).findFirst();
        }

        @Override
        public List<ScheduledTaskDefinition> findActiveGlobal() {
            return definitions.values().stream().filter(d -> d.appId() == null
                    && d.status() == io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus.ACTIVE).toList();
        }

        @Override
        public List<ScheduledTaskDefinition> findAllByCodeForRegistration(String code) {
            return definitions.values().stream().filter(d -> d.taskCode().equals(code)).toList();
        }

        @Override
        public boolean hasSchedulesOutsideApp(Long id, Long appId) { return false; }

        @Override
        public ScheduledTaskDefinitionPage pageVisible(ScheduledTaskDefinitionPageQuery query) { return page(query); }


        private final Map<Long, ScheduledTaskDefinition> definitions = new LinkedHashMap<>();

        @Override
        public void save(ScheduledTaskDefinition definition) {
            definitions.put(definition.id(), definition);
        }

        @Override
        public void insert(ScheduledTaskDefinition definition) {
            save(definition);
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskDefinition definition, long expectedVersionNo) {
            ScheduledTaskDefinition current = definitions.get(definition.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            save(definition);
            return true;
        }

        @Override
        public Optional<ScheduledTaskDefinition> findById(Long appId, Long definitionId) {
            return Optional.ofNullable(definitions.get(definitionId))
                    .filter(definition -> appId.equals(definition.appId()));
        }

        @Override
        public Optional<ScheduledTaskDefinition> findByCode(Long appId, String taskCode) {
            return definitions.values().stream()
                    .filter(definition -> appId.equals(definition.appId()))
                    .filter(definition -> definition.taskCode().equals(taskCode))
                    .findFirst();
        }

        @Override
        public List<ScheduledTaskDefinition> findActiveByAppId(Long appId) {
            return definitions.values().stream()
                    .filter(definition -> appId.equals(definition.appId()))
                    .sorted(Comparator.comparing(ScheduledTaskDefinition::id))
                    .toList();
        }

        @Override
        public ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query) {
            return new ScheduledTaskDefinitionPage(List.copyOf(definitions.values()), definitions.size(), 1, definitions.size());
        }
    }

    private static final class InMemoryScheduleRepository implements ScheduledTaskScheduleRepository {

        private final Map<Long, ScheduledTaskSchedule> schedules = new LinkedHashMap<>();
        private boolean runningTriggerExists;

        @Override
        public void insert(ScheduledTaskSchedule schedule) {
            schedules.put(schedule.id(), schedule);
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskSchedule schedule, long expectedVersionNo) {
            ScheduledTaskSchedule current = schedules.get(schedule.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            schedules.put(schedule.id(), schedule);
            return true;
        }

        @Override
        public Optional<ScheduledTaskSchedule> findById(Long tenantId, Long scheduleId) {
            return Optional.ofNullable(schedules.get(scheduleId))
                    .filter(schedule -> schedule.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ScheduledTaskSchedule> findById(Long scheduleId) {
            return Optional.ofNullable(schedules.get(scheduleId));
        }

        @Override
        public Optional<ScheduledTaskSchedule> findByCode(Long tenantId, String scheduleCode) {
            return schedules.values().stream()
                    .filter(schedule -> schedule.tenantId().equals(tenantId))
                    .filter(schedule -> schedule.scheduleCode().equals(scheduleCode))
                    .findFirst();
        }

        @Override
        public List<ScheduledTaskSchedule> findEnabled() {
            return schedules.values().stream()
                    .filter(ScheduledTaskSchedule::enabled)
                    .toList();
        }

        @Override
        public boolean hasRunningTrigger(Long tenantId, Long scheduleId) {
            return runningTriggerExists;
        }

        @Override
        public ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query) {
            return new ScheduledTaskSchedulePage(new ArrayList<>(schedules.values()), schedules.size(), 1, schedules.size());
        }
    }

    private static final class InMemoryTriggerRecordRepository implements ScheduledTaskTriggerRecordRepository {
        @Override
        public java.util.List<io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord> findRunningPlatformByAsyncJobId(Long tenantId, Long asyncJobId) {
            throw new AssertionError("Unused test capability: ScheduledTaskTriggerRecordRepository.findRunningPlatformByAsyncJobId");
        }




        private final Map<Long, ScheduledTaskTriggerRecord> records = new LinkedHashMap<>();

        @Override
        public void insert(ScheduledTaskTriggerRecord record) {
            records.put(record.id(), record);
        }

        @Override
        public Optional<ScheduledTaskTriggerRecord> insertIfAbsent(ScheduledTaskTriggerRecord record) {
            Optional<ScheduledTaskTriggerRecord> existing = records.values().stream()
                    .filter(candidate -> candidate.tenantId().equals(record.tenantId()))
                    .filter(candidate -> candidate.scheduleId().equals(record.scheduleId()))
                    .filter(candidate -> candidate.scheduledFireAt().equals(record.scheduledFireAt()))
                    .filter(candidate -> candidate.fireInstanceKey().equals(record.fireInstanceKey()))
                    .findFirst();
            if (existing.isPresent()) {
                return existing;
            }
            insert(record);
            return Optional.of(record);
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskTriggerRecord record, long expectedVersionNo) {
            ScheduledTaskTriggerRecord current = records.get(record.id());
            long currentVersionNo = current == record ? expectedVersionNo : current.versionNo();
            if (current == null || currentVersionNo != expectedVersionNo) {
                return false;
            }
            records.put(record.id(), record);
            return true;
        }

        @Override
        public Optional<ScheduledTaskTriggerRecord> findById(Long tenantId, Long recordId) {
            return Optional.ofNullable(records.get(recordId))
                    .filter(record -> record.tenantId().equals(tenantId));
        }

        @Override
        public List<ScheduledTaskTriggerRecord> findRunningByAsyncJobId(Long tenantId, Long sourceAppId, Long asyncJobId) {
            return records.values().stream()
                    .filter(record -> record.tenantId().equals(tenantId))
                    .filter(record -> record.sourceAppId().equals(sourceAppId))
                    .filter(record -> asyncJobId.equals(record.asyncJobId()))
                    .filter(record -> record.status() == ScheduledTaskTriggerStatus.RUNNING)
                    .toList();
        }

        @Override
        public List<ScheduledTaskTriggerRecord> findRunningByScheduleId(Long tenantId, Long scheduleId) {
            return records.values().stream()
                    .filter(record -> record.tenantId().equals(tenantId))
                    .filter(record -> record.scheduleId().equals(scheduleId))
                    .filter(record -> record.status() == ScheduledTaskTriggerStatus.RUNNING)
                    .toList();
        }

        @Override
        public ScheduledTaskTriggerRecordPage page(ScheduledTaskTriggerRecordPageQuery query) {
            return new ScheduledTaskTriggerRecordPage(new ArrayList<>(records.values()), records.size(), 1, records.size());
        }

        private List<ScheduledTaskTriggerRecord> records() {
            return new ArrayList<>(records.values());
        }
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            AsyncJob current = jobs.get(job.jobId());
            if (current == null || current.versionNo() != expectedVersionNo) return false;
            jobs.put(job.jobId(), job);
            return true;
        }

        @Override
        public void insert(AsyncJob job) {
            jobs.put(job.jobId(), job);
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(jobs.get(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return Optional.ofNullable(jobs.get(jobId))
                    .filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return jobs.values().stream()
                    .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> job.tenantId().equals(tenantId))
                    .filter(job -> idempotencyKey.equals(job.idempotencyKey()))
                    .findFirst();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            return new AsyncJobPage(List.of(), 0, query.pageNo(), query.pageSize());
        }

        private List<AsyncJob> jobs() {
            return new ArrayList<>(jobs.values());
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            throw new UnsupportedOperationException("test fixture does not support findByIdForUpdate");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("test fixture does not support claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

}
