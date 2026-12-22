package io.saasforge.app.workflow.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobEntity;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobEntityConverter;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.runtime.ExecuteReadyGraphNodesCommand;
import io.saasforge.workflow.core.runtime.ExpireDueWorkflowApprovalsCommand;
import io.saasforge.workflow.core.runtime.RescheduleDueGraphRetriesCommand;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkflowAsyncContinuationIntegrationTest {

    @ParameterizedTest
    @CsvSource({"21,201,2001", "22,202,2002"})
    void scheduledWorkflowContinuesSameJobBeyondRetryBudgetAndSleepsUntilDeadline(
            Long tenantId, Long appId, Long instanceId) {
        Instant submittedAt = Instant.parse("2026-09-07T10:00:00Z");
        Instant firstDue = submittedAt.plusSeconds(3600);
        Instant waitDeadline = firstDue.plusSeconds(7200);
        MutableClock clock = new MutableClock(submittedAt);
        MemoryRepository repository = new MemoryRepository();
        List<Long> triggeredJobIds = new ArrayList<>();
        List<String> hooks = new ArrayList<>();
        AsyncJobService service = new AsyncJobService(repository, () -> 7001L, clock,
                new io.saasforge.asynctask.port.AsyncJobTrigger() {
                    public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
                        return mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED
                                || mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD;
                    }
                    public void trigger(AsyncJob job) { triggeredJobIds.add(job.jobId()); }
                });
        AsyncTaskWorkflowGraphExecutionScheduler bridge = new AsyncTaskWorkflowGraphExecutionScheduler(service);
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        WorkflowTemplate template = mock(WorkflowTemplate.class);
        when(template.appId()).thenReturn(appId);
        when(engine.templateForRun(tenantId, instanceId)).thenReturn(template);
        AtomicInteger batches = new AtomicInteger();
        when(engine.executeReadyNodes(any())).thenAnswer(invocation -> {
            batches.incrementAndGet();
            return AsyncTaskWorkflowGraphExecutionScheduler.DEFAULT_MAX_EXECUTIONS;
        });
        when(engine.nextExecutionAt(appId, tenantId, instanceId)).thenAnswer(invocation -> {
            if (batches.get() < 5) { return Optional.of(clock.instant()); }
            if (batches.get() == 5) { return Optional.of(waitDeadline); }
            return Optional.empty();
        });
        AsyncJobWorker worker = new AsyncJobWorker(repository,
                List.of(new WorkflowGraphExecuteReadyAsyncJobHandler(engine)), clock, Duration.ofSeconds(1),
                new AsyncHookDispatcher(List.of(new AsyncJobHook() {
                    @Override public void onSucceeded(AsyncJob job) { hooks.add("succeeded:" + job.jobId()); }
                    @Override public void onFailed(AsyncJob job) { hooks.add("failed:" + job.jobId()); }
                    @Override public void onRetryScheduled(AsyncJob job) { hooks.add("retry:" + job.jobId()); }
                    @Override public void onCancelled(AsyncJob job) { hooks.add("cancelled:" + job.jobId()); }
                })));

        bridge.schedule(new ScheduleWorkflowGraphExecutionCommand(tenantId, appId, instanceId,
                "START", "start-1", PrincipalType.SYSTEM, null, "integration:start-1", firstDue));
        AsyncJob scheduled = repository.findById(7001L).orElseThrow();
        assertThat(scheduled.tenantId()).isEqualTo(tenantId);
        assertThat(scheduled.sourceAppId()).isEqualTo(appId);
        assertThat(scheduled.requestedBy().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(scheduled.requestedBy().actorId()).isNull();
        assertThat(scheduled.payload()).containsEntry("executionReference", "integration:start-1");
        assertThat(scheduled.nextRunAt()).isEqualTo(firstDue);
        assertThat(scheduled.timeoutAt()).isEqualTo(firstDue.plus(Duration.ofMinutes(10)));
        assertThat(scheduled.retryOnTimeout()).isTrue();
        assertThat(worker.runById(7001L)).isFalse();
        clock.advanceTo(firstDue.minusMillis(1));
        assertThat(worker.runNext()).isFalse();
        verify(engine, never()).executeReadyNodes(any());

        clock.advanceTo(firstDue);
        for (int batch = 1; batch <= 5; batch++) {
            assertThat(worker.runNext()).isTrue();
            AsyncJob pending = repository.findById(7001L).orElseThrow();
            assertThat(pending.status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(pending.attempts()).isEqualTo(batch);
            assertThat(pending.retryBaselineAttempt()).isEqualTo(batch);
            assertThat(pending.finishedAt()).isNull();
            assertThat(pending.payload()).containsEntry("executionReference", "integration:start-1");
            assertThat(hooks).isEmpty();
        }
        AsyncJob waiting = repository.findById(7001L).orElseThrow();
        assertThat(waiting.attempts()).isGreaterThan(waiting.maxAttempts());
        assertThat(waiting.nextRunAt()).isEqualTo(waitDeadline);
        assertThat(waiting.timeoutAt()).isEqualTo(waitDeadline.plus(Duration.ofMinutes(10)));
        assertThat(worker.runById(7001L)).isFalse();
        clock.advanceTo(waitDeadline.minusMillis(1));
        assertThat(worker.runNext()).isFalse();
        assertThat(batches).hasValue(5);

        clock.advanceTo(waitDeadline);
        assertThat(worker.runNext()).isTrue();
        AsyncJob completed = repository.findById(7001L).orElseThrow();
        assertThat(completed.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(completed.attempts()).isEqualTo(6);
        assertThat(completed.finishedAt()).isEqualTo(waitDeadline);
        assertThat(completed.resultPayload()).containsEntry("workflowInstanceId", instanceId.toString())
                .containsEntry("executedNodeCount", AsyncTaskWorkflowGraphExecutionScheduler.DEFAULT_MAX_EXECUTIONS);
        assertThat(hooks).containsExactly("succeeded:7001");
        assertThat(triggeredJobIds).containsExactly(7001L);
        assertThat(repository.rows).hasSize(1);
        assertThat(worker.runNext()).isFalse();
        assertThat(repository.findById(tenantId, appId + 1, 7001L)).isEmpty();
        assertThat(repository.findById(tenantId + 1, appId, 7001L)).isEmpty();
        verify(engine, times(6)).templateForRun(tenantId, instanceId);
        verify(engine, times(6)).nextExecutionAt(appId, tenantId, instanceId);
        verify(engine, times(6)).recoverExpiredAttempts(tenantId, instanceId, 50);
        verify(engine, times(6)).expireDueWaits(tenantId, instanceId, 50);
        verify(engine, times(6)).rescheduleDueRetries(new RescheduleDueGraphRetriesCommand(tenantId, instanceId, 50));
        verify(engine, times(6)).expireDueApprovals(new ExpireDueWorkflowApprovalsCommand(tenantId, instanceId, 50));
        ArgumentCaptor<ExecuteReadyGraphNodesCommand> commands = ArgumentCaptor.forClass(ExecuteReadyGraphNodesCommand.class);
        verify(engine, times(6)).executeReadyNodes(commands.capture());
        assertThat(commands.getAllValues()).allSatisfy(command -> {
            assertThat(command.tenantId()).isEqualTo(tenantId);
            assertThat(command.workflowInstanceId()).isEqualTo(instanceId);
            assertThat(command.maxExecutions()).isEqualTo(50);
        });
    }

    /** Keeps snapshots separate so the worker must persist its versioned state transitions. */
    private static final class MemoryRepository implements AsyncJobRepository {
        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }
        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findLatestByBusinessReference");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findFailedByBizIds");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findRunnableAfter");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.claimWaitingTimedOut");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.claimRunningTimedOut");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.claimQueuedTimedOut");
        }
        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.page");
        }
        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.pageVisible");
        }
        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.pageByJobTypes");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findRetentionCandidates");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findRunningTimedOut");
        }
        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.deleteIfVersionMatches");
        }
        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.deletePlatformIfVersionMatches");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findWaitingInputTimedOut");
        }
        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused test capability: AsyncJobRepository.findWaitingCallbackTimedOut");
        }

        private final Map<Long, AsyncJobEntity> rows = new LinkedHashMap<>();
        private final AsyncJobEntityConverter converter = new AsyncJobEntityConverter(new tools.jackson.databind.json.JsonMapper());

        @Override public synchronized void insert(AsyncJob job) {
            if (rows.containsKey(job.jobId())) { throw new IllegalStateException("duplicate job"); }
            rows.put(job.jobId(), converter.toEntity(job));
        }
        @Override public synchronized boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            AsyncJobEntity existing = rows.get(job.jobId());
            if (existing == null || existing.getVersionNo() != expectedVersionNo
                    || !existing.getTenantId().equals(job.tenantId())) { return false; }
            rows.put(job.jobId(), converter.toEntity(job));
            return true;
        }
        @Override public synchronized Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(rows.get(jobId)).map(converter::toDomain);
        }
        @Override public synchronized Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }
        @Override public synchronized Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return rows.values().stream().map(converter::toDomain)
                    .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> job.tenantId().equals(tenantId) && idempotencyKey.equals(job.idempotencyKey())).findFirst();
        }
        @Override public synchronized Optional<AsyncJob> findNextRunnable(Instant now) {
            return findRunnable(now, 1).stream().findFirst();
        }
        @Override public synchronized List<AsyncJob> findRunnable(Instant now, int limit) {
            return rows.values().stream().map(converter::toDomain).filter(job -> job.runnableAt(now)).limit(limit).toList();
        }
        @Override public synchronized List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return rows.values().stream().map(converter::toDomain)
                    .filter(job -> job.tenantId().equals(tenantId) && job.runnableAt(now)).limit(limit).toList();
        }
        @Override public synchronized Optional<AsyncJob> claimById(Long jobId, Instant now) {
            Optional<AsyncJob> candidate = findById(jobId).filter(job -> job.runnableAt(now));
            candidate.ifPresent(job -> {
                long version = job.versionNo();
                job.markRunning(now);
                if (!updateIfVersionMatches(job, version)) { throw new IllegalStateException("claim lost"); }
            });
            return candidate;
        }
        @Override public synchronized List<AsyncJob> claimRunnable(Instant now, int limit) {
            return findRunnable(now, limit).stream().map(job -> claimById(job.jobId(), now).orElseThrow()).toList();
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;
        private MutableClock(Instant now) { this.now = now; }
        private void advanceTo(Instant next) { now = next; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
