package io.saasforge.agent.adapter.asynctask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.execution.AgentExecutionCommand;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.execution.AgentRunDispatchRequest;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

class AgentRunAsyncTaskAdapterTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T11:00:00Z");

    @Test
    void dispatchSubmitsThreadAsyncJobAndReturnsPersistedJobDeadline() {
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        RecordingTrigger trigger = new RecordingTrigger();
        AsyncJobService jobService =
                new AsyncJobService(jobs, () -> 7001L, Clock.fixed(NOW, ZoneOffset.UTC), trigger);
        AsyncTaskAgentRunDispatchAdapter adapter =
                new AsyncTaskAgentRunDispatchAdapter(jobService, 3, 20);

        var result = adapter.dispatch(request());

        assertThat(result.asyncJobId()).isEqualTo(7001L);
        assertThat(result.deadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        AsyncJob job = jobs.rows.get(7001L);
        assertThat(job.tenantId()).isEqualTo(SCOPE.tenantId());
        assertThat(job.sourceAppId()).isEqualTo(SCOPE.sourceAppId());
        assertThat(job.jobId()).isEqualTo(7001L);
        assertThat(job.requestedBy())
                .isEqualTo(new AsyncJobRequester(PrincipalType.SYS_USER, 501L));
        assertThat(job.jobType()).isEqualTo(AgentRunAsyncJobSubmission.JOB_TYPE);
        assertThat(job.bizType()).isEqualTo(AgentRunAsyncJobSubmission.BIZ_TYPE);
        assertThat(job.bizId()).isEqualTo("3001");
        assertThat(job.payload()).isEqualTo(Map.of("runId", "3001"));
        assertThat(job.idempotencyKey()).isEqualTo("agent-run:3001");
        assertThat(job.maxAttempts()).isEqualTo(3);
        assertThat(job.priority()).isEqualTo(20);
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(job.timeoutAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(trigger.jobs).containsOnly(job);
    }

    @Test
    void dispatchCarriesOptionalAsyncJobMetadataWithoutChangingStandalonePayloadShape() {
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        RecordingTrigger trigger = new RecordingTrigger();
        AsyncJobService jobService =
                new AsyncJobService(jobs, () -> 7001L, Clock.fixed(NOW, ZoneOffset.UTC), trigger);
        AsyncTaskAgentRunDispatchAdapter adapter =
                new AsyncTaskAgentRunDispatchAdapter(jobService, 3, 20);

        adapter.dispatch(
                request(
                        Map.of(
                                "origin", "WORKFLOW",
                                "workflowInstanceId", "9001",
                                "workflowNodeRunId", "9101")));

        AsyncJob job = jobs.rows.get(7001L);
        assertThat(job.payload()).containsEntry("runId", "3001");
        assertThat(job.payload())
                .containsEntry(
                        "metadata",
                        Map.of(
                                "origin", "WORKFLOW",
                                "workflowInstanceId", "9001",
                                "workflowNodeRunId", "9101"));
    }

    @Test
    void dispatchReusesExistingMatchingAsyncJobWithoutDuplicateInsert() {
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        RecordingTrigger trigger = new RecordingTrigger();
        AsyncJob existing = asyncJob(7001L, AgentRunAsyncJobSubmission.payloadFor(3001L));
        jobs.insert(existing);
        AsyncJobService jobService =
                new AsyncJobService(jobs, () -> 9999L, Clock.fixed(NOW, ZoneOffset.UTC), trigger);
        AsyncTaskAgentRunDispatchAdapter adapter =
                new AsyncTaskAgentRunDispatchAdapter(jobService, 3, 20);

        var result = adapter.dispatch(request());

        assertThat(result.asyncJobId()).isEqualTo(7001L);
        assertThat(jobs.insertCalls).isEqualTo(1);
        assertThat(trigger.jobs).isEmpty();
    }

    @Test
    void handlerRunsAgentExecutionPortAndMapsCompletedOutcome() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunAsyncJobHandler handler = handler(runner, queuedRun(7001L));
        AsyncJob job =
                runningAsyncJob(
                        7001L,
                        AgentRunAsyncJobSubmission.payloadFor(3001L, Map.of("origin", "WORKFLOW")));
        when(runner.execute(new AgentExecutionCommand(SCOPE, 3001L, 7001L, 1)))
                .thenReturn(new AgentExecutionResult.Completed(3001L, 9001L, 2L));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload()).containsEntry("runId", "3001");
        assertThat(result.resultPayload()).containsEntry("runStatus", "SUCCEEDED");
        assertThat(result.resultPayload()).containsEntry("finalMessageId", "9001");
        assertThat(result.resultPayload()).containsEntry("eventSequence", "2");
        verify(runner).execute(new AgentExecutionCommand(SCOPE, 3001L, 7001L, 1));
    }

    @Test
    void handlerMapsWaitingApprovalOutcomeToWaitingInputAsyncJobResult() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunAsyncJobHandler handler = handler(runner, queuedRun(7001L));
        AsyncJob job = runningAsyncJob(7001L, AgentRunAsyncJobSubmission.payloadFor(3001L));
        when(runner.execute(new AgentExecutionCommand(SCOPE, 3001L, 7001L, 1)))
                .thenReturn(
                        new AgentExecutionResult.Waiting(
                                3001L,
                                AgentRunStatus.WAITING_APPROVAL,
                                "AGENT_APPROVAL_REQUIRED",
                                8001L));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_INPUT);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("AGENT_APPROVAL_REQUIRED");
        assertThat(result.resultPayload()).containsEntry("runStatus", "WAITING_APPROVAL");
        assertThat(result.resultPayload()).containsEntry("safeCode", "AGENT_APPROVAL_REQUIRED");
        assertThat(result.resultPayload()).containsEntry("approvalId", "8001");
    }

    @Test
    void handlerRejectsWrongJobTypeAndInvalidPayloadAsPermanentFailure() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunAsyncJobHandler handler = handler(runner, queuedRun(7001L));

        AsyncJobResult wrongType =
                handler.handle(
                        AsyncJob.create(
                                SCOPE.tenantId(),
                                SCOPE.sourceAppId(),
                                7001L,
                                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                                "other.job",
                                AgentRunAsyncJobSubmission.BIZ_TYPE,
                                "3001",
                                AgentRunAsyncJobSubmission.payloadFor(3001L),
                                3,
                                "agent-run:3001",
                                AsyncJobTriggerMode.SCHEDULED,
                                0,
                                Duration.ofMinutes(5),
                                "trace-1",
                                NOW));
        AsyncJobResult invalidPayload = handler.handle(asyncJob(7002L, Map.of("run", "3001")));

        assertThat(wrongType.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(wrongType.retryable()).isFalse();
        assertThat(wrongType.errorMessage()).isEqualTo("AGENT_RUN_JOB_TYPE_MISMATCH");
        assertThat(invalidPayload.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(invalidPayload.retryable()).isFalse();
        assertThat(invalidPayload.errorMessage()).isEqualTo("AGENT_RUN_JOB_PAYLOAD_INVALID");
        verifyNoInteractions(runner);
    }

    @Test
    void handlerRejectsBizScopeMismatchWithoutRunningAgent() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunAsyncJobHandler handler = handler(runner, queuedRun(7001L));
        AsyncJob wrongBizType =
                AsyncJob.create(
                        SCOPE.tenantId(),
                        SCOPE.sourceAppId(),
                        7001L,
                        new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                        AgentRunAsyncJobSubmission.JOB_TYPE,
                        "OTHER_BIZ",
                        "3001",
                        AgentRunAsyncJobSubmission.payloadFor(3001L),
                        3,
                        "agent-run:3001",
                        AsyncJobTriggerMode.SCHEDULED,
                        0,
                        Duration.ofMinutes(5),
                        "trace-1",
                        NOW);
        AsyncJob wrongBizId =
                AsyncJob.create(
                        SCOPE.tenantId(),
                        SCOPE.sourceAppId(),
                        7002L,
                        new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                        AgentRunAsyncJobSubmission.JOB_TYPE,
                        AgentRunAsyncJobSubmission.BIZ_TYPE,
                        "9999",
                        AgentRunAsyncJobSubmission.payloadFor(3001L),
                        3,
                        "agent-run:3001",
                        AsyncJobTriggerMode.SCHEDULED,
                        0,
                        Duration.ofMinutes(5),
                        "trace-1",
                        NOW);

        AsyncJobResult wrongBizTypeResult = handler.handle(wrongBizType);
        AsyncJobResult wrongBizIdResult = handler.handle(wrongBizId);

        assertThat(wrongBizTypeResult.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(wrongBizTypeResult.retryable()).isFalse();
        assertThat(wrongBizTypeResult.errorMessage()).isEqualTo("AGENT_RUN_JOB_BIZ_SCOPE_MISMATCH");
        assertThat(wrongBizIdResult.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(wrongBizIdResult.retryable()).isFalse();
        assertThat(wrongBizIdResult.errorMessage()).isEqualTo("AGENT_RUN_JOB_BIZ_SCOPE_MISMATCH");
        verifyNoInteractions(runner);
    }

    @Test
    void handlerRejectsMissingOrMismatchedRunAssociationBeforeRunner() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunRepository missingRuns = mock(AgentRunRepository.class);
        when(missingRuns.findById(SCOPE, 3001L)).thenReturn(Optional.empty());
        AgentRunAsyncJobHandler missingHandler = new AgentRunAsyncJobHandler(runner, missingRuns);
        AsyncJob job = runningAsyncJob(7001L, AgentRunAsyncJobSubmission.payloadFor(3001L));

        AsyncJobResult missing = missingHandler.handle(job);

        assertThat(missing.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(missing.retryable()).isFalse();
        assertThat(missing.errorMessage()).isEqualTo("AGENT_RUN_JOB_SCOPE_MISMATCH");
        verifyNoInteractions(runner);

        AgentRunRepository mismatchedRuns = mock(AgentRunRepository.class);
        when(mismatchedRuns.findById(SCOPE, 3001L)).thenReturn(Optional.of(queuedRun(9999L)));
        AgentRunAsyncJobHandler mismatchedHandler =
                new AgentRunAsyncJobHandler(runner, mismatchedRuns);

        AsyncJobResult mismatched = mismatchedHandler.handle(job);

        assertThat(mismatched.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(mismatched.retryable()).isFalse();
        assertThat(mismatched.errorMessage()).isEqualTo("AGENT_RUN_JOB_SCOPE_MISMATCH");
        verifyNoInteractions(runner);
    }

    @Test
    void handlerMapsFailureCancelledAndExpiredOutcomesToAsyncJobResult() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunAsyncJobHandler handler = handler(runner, queuedRun(7001L));
        AsyncJob job = runningAsyncJob(7001L, AgentRunAsyncJobSubmission.payloadFor(3001L));
        when(runner.execute(new AgentExecutionCommand(SCOPE, 3001L, 7001L, 1)))
                .thenReturn(
                        new AgentExecutionResult.RetryableFailure(3001L, "AGENT_MODEL_RETRYABLE"))
                .thenReturn(
                        new AgentExecutionResult.PermanentFailure(3001L, "AGENT_POLICY_REJECTED"))
                .thenReturn(new AgentExecutionResult.Cancelled(3001L, "AGENT_RUN_CANCELLED"))
                .thenReturn(new AgentExecutionResult.Expired(3001L, "AGENT_RUN_TIMEOUT"));

        AsyncJobResult retryable = handler.handle(job);
        AsyncJobResult permanent = handler.handle(job);
        AsyncJobResult cancelled = handler.handle(job);
        AsyncJobResult expired = handler.handle(job);

        assertThat(retryable.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(retryable.retryable()).isTrue();
        assertThat(retryable.errorMessage()).isEqualTo("AGENT_MODEL_RETRYABLE");
        assertThat(permanent.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(permanent.retryable()).isFalse();
        assertThat(permanent.errorMessage()).isEqualTo("AGENT_POLICY_REJECTED");
        assertThat(cancelled.outcome()).isEqualTo(AsyncJobResultOutcome.CANCELLED);
        assertThat(cancelled.errorMessage()).isEqualTo("AGENT_RUN_CANCELLED");
        assertThat(expired.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(expired.retryable()).isFalse();
        assertThat(expired.errorMessage()).isEqualTo("AGENT_RUN_TIMEOUT");
        assertThat(expired.resultPayload()).containsEntry("safeCode", "AGENT_RUN_TIMEOUT");
    }

    @Test
    void handlerMapsUnclassifiedRuntimeExceptionToPermanentFailureWithoutLeakingExceptionMessage() {
        AgentExecutionPort runner = mock(AgentExecutionPort.class);
        AgentRunAsyncJobHandler handler = handler(runner, queuedRun(7001L));
        AsyncJob job = runningAsyncJob(7001L, AgentRunAsyncJobSubmission.payloadFor(3001L));
        when(runner.execute(any(AgentExecutionCommand.class)))
                .thenThrow(new IllegalStateException("provider key leaked"));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("AGENT_RUNTIME_OUTCOME_UNKNOWN");
        assertThat(result.resultPayload()).isEmpty();
    }

    @Test
    void hookAcceptsAgentJobPayloadWithOptionalMetadata() {
        AgentRunResumeCoordinator resumeCoordinator = mock(AgentRunResumeCoordinator.class);
        AgentRunDeliveryReconciliationService deliveryService =
                mock(AgentRunDeliveryReconciliationService.class);
        AgentRunAsyncJobHook hook =
                new AgentRunAsyncJobHook(
                        resumeCoordinator,
                        deliveryService,
                        org.mockito.Mockito.mock(
                                io.saasforge.ai.application.AiInvocationLifecycleService.class));

        hook.onWaitingInput(
                asyncJob(
                        7001L,
                        AgentRunAsyncJobSubmission.payloadFor(
                                3001L, Map.of("origin", "WORKFLOW"))));

        verify(resumeCoordinator).resumeIfReady(SCOPE, 3001L, 7001L);
    }

    private static AgentRunAsyncJobHandler handler(AgentExecutionPort runner, AgentRun run) {
        AgentRunRepository runs = mock(AgentRunRepository.class);
        when(runs.findById(SCOPE, 3001L)).thenReturn(Optional.of(run));
        return new AgentRunAsyncJobHandler(runner, runs);
    }

    private static AgentRun queuedRun(Long asyncJobId) {
        return AgentRun.queue(
                3001L,
                SCOPE,
                1001L,
                2001L,
                4001L,
                asyncJobId,
                "run-idem-1",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                new AgentRunIdentitySnapshot(
                        SCOPE.sourceAppId(),
                        "platform",
                        "Platform Console",
                        1L,
                        SCOPE.tenantId(),
                        PrincipalType.SYS_USER,
                        501L,
                        AuthenticationMethod.BEARER,
                        9001L,
                        "trace-1",
                        "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                        "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
                        "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
                        "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"),
                NOW,
                NOW.plus(Duration.ofMinutes(15)));
    }

    private static AgentRunDispatchRequest request() {
        return request(Map.of());
    }

    private static AgentRunDispatchRequest request(Map<String, Object> asyncJobMetadata) {
        return new AgentRunDispatchRequest(
                SCOPE,
                1001L,
                3001L,
                PrincipalType.SYS_USER,
                501L,
                "submit-idem-1",
                "trace-1",
                asyncJobMetadata,
                Duration.ofMinutes(15));
    }

    private static AsyncJob asyncJob(Long jobId, Map<String, Object> payload) {
        return AsyncJob.create(
                SCOPE.tenantId(),
                SCOPE.sourceAppId(),
                jobId,
                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                AgentRunAsyncJobSubmission.JOB_TYPE,
                AgentRunAsyncJobSubmission.BIZ_TYPE,
                "3001",
                payload,
                3,
                "agent-run:3001",
                AsyncJobTriggerMode.THREAD,
                0,
                Duration.ofMinutes(5),
                "trace-1",
                NOW);
    }

    private static AsyncJob runningAsyncJob(Long jobId, Map<String, Object> payload) {
        AsyncJob job = asyncJob(jobId, payload);
        job.markRunning(NOW);
        return job;
    }

    private static final class RecordingTrigger implements AsyncJobTrigger {

        private final List<AsyncJob> jobs = new ArrayList<>();

        @Override
        public boolean supports(AsyncJobTriggerMode mode) {
            return mode == AsyncJobTriggerMode.THREAD;
        }

        @Override
        public void trigger(AsyncJob job) {
            jobs.add(job);
        }
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> rows = new HashMap<>();
        private int insertCalls;

        @Override
        public void insert(AsyncJob job) {
            insertCalls++;
            rows.put(job.jobId(), job);
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(rows.get(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return Optional.ofNullable(rows.get(jobId))
                    .filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return rows.values().stream()
                    .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> job.tenantId().equals(tenantId))
                    .filter(job -> job.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public Optional<AsyncJob> findLatestByBusinessReference(
                Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            return rows.values().stream()
                    .filter(job -> job.tenantId().equals(tenantId))
                    .filter(job -> job.sourceAppId().equals(sourceAppId))
                    .filter(job -> job.jobType().equals(jobType))
                    .filter(job -> job.bizType().equals(bizType))
                    .filter(job -> job.bizId().equals(bizId))
                    .findFirst();
        }

        @Override
        public List<AsyncJob> findFailedByBizIds(
                Long tenantId, String jobType, String bizType, Collection<String> bizIds) {
            return List.of();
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
            throw new UnsupportedOperationException("not needed by test");
        }

        @Override
        public AsyncJobPage pageByJobTypes(AsyncJobPageQuery query, Set<String> jobTypes) {
            throw new UnsupportedOperationException("not needed by test");
        }

        @Override
        public List<AsyncJob> findRetentionCandidates(
                Long tenantId,
                Long sourceAppId,
                Set<String> jobTypes,
                Set<AsyncJobStatus> statuses,
                Instant cutoff,
                Instant cursorAt,
                Long cursorId,
                int limit,
                Long excludedJobId) {
            return List.of();
        }
        @Override
        public boolean updateIfVersionMatches(io.saasforge.asynctask.core.AsyncJob job, long expectedVersionNo) {
            return rows.containsKey(job.jobId()) && job.versionNo() == expectedVersionNo + 1;
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            throw new UnsupportedOperationException("Not exercised by this fixture: findByIdForUpdate");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("Not exercised by this fixture: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("Not exercised by this fixture: pageVisible");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("Not exercised by this fixture: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("Not exercised by this fixture: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("Not exercised by this fixture: findWaitingCallbackTimedOut");
        }

    }
}
