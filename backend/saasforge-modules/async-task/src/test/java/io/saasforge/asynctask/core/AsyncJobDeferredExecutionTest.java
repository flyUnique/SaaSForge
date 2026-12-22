package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobDeferredExecutionTest {
    private static final Instant NOW = Instant.parse("2026-09-07T09:00:00Z");
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    @Test void absoluteDeadlineIsImmutableAcrossIdempotentReuseAndAppScope() {
        var repository=new InMemoryAsyncJobRepository();
        var ids=new java.util.concurrent.atomic.AtomicLong(90);
        var service=new AsyncJobService(repository,ids::incrementAndGet,Clock.fixed(NOW,ZoneOffset.UTC),
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
        var command=new SubmitAsyncJobCommand(1L,10L,"child","owner","1",Map.of(),1,"fixed-child",AsyncJobTriggerMode.SCHEDULED,0,null);
        var first=service.submitOrGetWithDeadline(command,AsyncJobRequester.system(),NOW.plusSeconds(60));
        assertThat(service.submitOrGetWithDeadline(command,AsyncJobRequester.system(),NOW.plusSeconds(60)).jobId()).isEqualTo(first.jobId());
        assertThatThrownBy(() -> service.submitOrGetWithDeadline(command,AsyncJobRequester.system(),NOW.plusSeconds(120)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("another async job deadline");
        var otherApp=new SubmitAsyncJobCommand(1L,20L,"child","owner","1",Map.of(),1,"fixed-child",AsyncJobTriggerMode.SCHEDULED,0,null);
        assertThat(service.submitOrGetWithDeadline(otherApp,AsyncJobRequester.system(),NOW.plusSeconds(120)).jobId()).isNotEqualTo(first.jobId());
        assertThat(repository.findById(1L,first.jobId()).orElseThrow().timeoutAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test void anExpiredAbsoluteDeadlineCannotCreateAChildOrConsumeItsIdentity() {
        var repository=new InMemoryAsyncJobRepository();
        var ids=new java.util.concurrent.atomic.AtomicLong(90);
        var service=new AsyncJobService(repository,ids::incrementAndGet,Clock.fixed(NOW,ZoneOffset.UTC),
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
        var command=new SubmitAsyncJobCommand(1L,10L,"child","owner","1",Map.of(),1,"expired-child",AsyncJobTriggerMode.SCHEDULED,0,null);
        assertThatThrownBy(() -> service.submitOrGetWithDeadline(command,AsyncJobRequester.system(),NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expired");
        assertThat(ids).hasValue(90);
        assertThat(repository.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP,1L,10L,"expired-child")).isEmpty();
    }

    @Test
    void runningProgressRejectsWrongAppStaleAttemptCancellationAndExpiry() {
        for (long appId : List.of(1L, 2L)) {
            var repository = new InMemoryAsyncJobRepository();
            var job = AsyncJob.create(new SubmitAsyncJobCommand(1L, appId, "install", "package", "1",
                    Map.of(), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, TIMEOUT),
                    91L, AsyncJobRequester.system(), null, NOW);
            repository.insert(job);
            AsyncJob claimed = repository.claimById(job.jobId(), NOW).orElseThrow();
            var progress = new AsyncJobProgressService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

            assertThat(progress.updateRunningProgressIfAttemptMatches(1L, 3L - appId, 91L,
                    claimed.attempts(), 50, "wrong app")).isEmpty();
            assertThat(progress.updateRunningProgressIfAttemptMatches(1L, appId, 91L,
                    claimed.attempts() + 1, 50, "stale attempt")).isEmpty();
            assertThat(progress.updateRunningProgressIfAttemptMatches(1L, appId, 91L,
                    claimed.attempts(), 50, "installed 1/2")).isPresent();
            assertThat(repository.findById(91L).orElseThrow().progressPercent()).isEqualTo(50);

            var expired = new AsyncJobProgressService(repository, Clock.fixed(NOW.plus(TIMEOUT), ZoneOffset.UTC));
            assertThat(expired.updateRunningProgressIfAttemptMatches(1L, appId, 91L,
                    claimed.attempts(), 100, "expired")).isEmpty();
            var current = repository.findById(91L).orElseThrow();
            current.requestCancellation(NOW);
            repository.save(current);
            assertThat(progress.updateRunningProgressIfAttemptMatches(1L, appId, 91L,
                    claimed.attempts(), 100, "cancelled")).isEmpty();
            assertThat(repository.findById(91L).orElseThrow().progressDescription()).isEqualTo("installed 1/2");
        }
    }

    @Test
    void delayedSubmissionAnchorsTimeoutAndEarlySignalsCannotClaim() {
        var repository = new InMemoryAsyncJobRepository();
        for (AsyncJobTriggerMode mode : AsyncJobTriggerMode.values()) {
            var command = command(mode, NOW.plusSeconds(3600), false, 3);
            var job = AsyncJob.create(command, (long) mode.ordinal() + 1,
                    new AsyncJobRequester(PrincipalType.SYSTEM, null), "trace", NOW);
            repository.insert(job);
            assertThat(job.nextRunAt()).isEqualTo(NOW.plusSeconds(3600));
            assertThat(job.timeoutAt()).isEqualTo(NOW.plusSeconds(4200));
            assertThat(repository.claimById(job.jobId(), NOW.plusSeconds(3599))).isEmpty();
            assertThat(repository.claimById(job.jobId(), NOW.plusSeconds(3600))).isPresent();
        }
        assertThat(AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, NOW.minusSeconds(5), false, 3),
                9L, AsyncJobRequester.system(), null, NOW).nextRunAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> new SubmitAsyncJobCommand(1L, 2L, "deferred", "generic", "1", Map.of(),
                3, null, AsyncJobTriggerMode.SCHEDULED, 0, null, NOW, true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void successfulReschedulePersistsSameJobAndResetsFailureBudgetWithoutResettingAttempts() {
        var repository = new InMemoryAsyncJobRepository();
        var hooks = new ArrayList<String>();
        var dispatcher = new AsyncHookDispatcher(List.of(new AsyncJobHook() {
            public void onSucceeded(AsyncJob job) { hooks.add("success"); }
            public void onFailed(AsyncJob job) { hooks.add("failed"); }
            public void onRetryScheduled(AsyncJob job) { hooks.add("retry"); }
        }));
        var job = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 2), 11L,
                AsyncJobRequester.system(), null, NOW);
        repository.insert(job);
        AsyncJobHandler handler = new AsyncJobHandler() {
            public String jobType() { return "deferred"; }
            public AsyncJobResult handle(AsyncJob current) {
                return current.attempts() <= 3
                        ? AsyncJobResult.rescheduleAt(NOW.plusSeconds(current.attempts() * 60L), Map.of("batch", current.attempts()))
                        : AsyncJobResult.failure("temporary");
            }
        };
        for (int batch = 0; batch < 3; batch++) {
            assertThat(worker(repository, handler, NOW.plusSeconds(batch * 60L), dispatcher).runNext()).isTrue();
            var saved = repository.findById(11L).orElseThrow();
            assertThat(saved.status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(saved.attempts()).isEqualTo(batch + 1);
            assertThat(saved.retryBaselineAttempt()).isEqualTo(batch + 1);
            assertThat(saved.retryAttempts()).isZero();
            assertThat(saved.timeoutAt()).isEqualTo(saved.nextRunAt().plus(TIMEOUT));
            assertThat(saved.resultPayload()).containsEntry("batch", batch + 1);
            assertThat(saved.finishedAt()).isNull();
        }
        assertThat(hooks).isEmpty();
        worker(repository, handler, NOW.plusSeconds(180), dispatcher).runNext();
        assertThat(repository.findById(11L).orElseThrow().status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        worker(repository, handler, NOW.plusSeconds(181), dispatcher).runNext();
        assertThat(repository.findById(11L).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(repository.findById(11L).orElseThrow().attempts()).isEqualTo(5);
        assertThat(repository.findById(11L).orElseThrow().retryAttempts()).isOne();
        assertThat(hooks).containsExactly("retry", "failed");
    }

    @Test
    void resourceWaitPreservesPreviousFailuresAndOriginalDeadlineWithMonotonicAttempts() {
        var job = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 2), 12L,
                AsyncJobRequester.system(), null, NOW);
        var transitions = new AsyncJobResultTransitionService(Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1), AsyncHookDispatcher.noop());
        job.markRunning(NOW);
        transitions.apply(job, AsyncJobResult.failure("real failure"));
        Instant deadline = job.timeoutAt();
        job.markRunning(NOW.plusSeconds(1));
        transitions.apply(job, resourceWait(NOW.plusSeconds(5)));
        assertThat(job.attempts()).isEqualTo(2);
        assertThat(job.retryBaselineAttempt()).isOne();
        assertThat(job.timeoutAt()).isEqualTo(deadline);
        job.markRunning(NOW.plusSeconds(5));
        transitions.apply(job, resourceWait(NOW.plusSeconds(6)));
        assertThat(job.attempts()).isEqualTo(3);
        assertThat(job.retryBaselineAttempt()).isEqualTo(2);
        assertThat(job.timeoutAt()).isEqualTo(deadline);
        job.markRunning(NOW.plusSeconds(6));
        transitions.apply(job, AsyncJobResult.failure("second real failure"));
        assertThat(job.status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(job.attempts()).isEqualTo(4);
    }

    private static AsyncJobResult resourceWait(Instant nextRunAt) {
        return AsyncJobResult.rescheduleAtPreservingRetryBudget(nextRunAt, Map.of("reason", "RESOURCE_WAIT"));
    }

    @Test
    void retryableFailureCanHonorUpstreamRetryTimeWithoutResettingFailureBudget() {
        var job = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 3), 12L,
                AsyncJobRequester.system(), null, NOW);
        job.markRunning(NOW);
        Instant upstreamRetryAt = NOW.plusSeconds(30);

        new AsyncJobResultTransitionService(
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(10),
                AsyncHookDispatcher.noop()
        ).apply(job, AsyncJobResult.failureNotBefore("provider timeout", upstreamRetryAt));

        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(job.nextRunAt()).isEqualTo(upstreamRetryAt);
        assertThat(job.retryBaselineAttempt()).isZero();
        assertThat(job.attempts()).isOne();
    }

    @Test
    void retryableFailureDoesNotShortenTheSaaSForgeBackoff() {
        var job = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 3), 13L,
                AsyncJobRequester.system(), null, NOW);
        job.markRunning(NOW);

        new AsyncJobResultTransitionService(
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(60),
                AsyncHookDispatcher.noop()
        ).apply(job, AsyncJobResult.failureNotBefore("provider timeout", NOW.plusSeconds(30)));

        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(job.nextRunAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void timeoutRecoveryIsAtomicFencedBoundedAndDispatchesRetryInsteadOfFailure() {
        var repository = new InMemoryAsyncJobRepository();
        var job = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 2), 21L,
                AsyncJobRequester.system(), null, NOW);
        repository.insert(job);
        var firstClaim = repository.claimById(21L, NOW).orElseThrow();
        var hooks = new ArrayList<String>();
        var dispatcher = new AsyncHookDispatcher(List.of(new AsyncJobHook() {
            public void onFailed(AsyncJob current) { hooks.add("failed"); }
            public void onRetryScheduled(AsyncJob current) { hooks.add("retry"); }
        }));
        var scanner = new AsyncJobWorker(repository, List.of(), Clock.fixed(NOW.plus(TIMEOUT), ZoneOffset.UTC),
                Duration.ofSeconds(1), dispatcher);
        assertThat(scanner.expireRunningJobs(1)).isOne();
        var recovered = repository.findById(21L).orElseThrow();
        assertThat(recovered.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(recovered.timeoutAt()).isEqualTo(NOW.plus(TIMEOUT.multipliedBy(2)));
        assertThat(recovered.finishedAt()).isNull();
        assertThat(hooks).containsExactly("retry");
        firstClaim.markSucceeded(Map.of("stale", true), NOW.plus(TIMEOUT));
        assertThat(repository.updateIfVersionMatches(firstClaim, firstClaim.versionNo() - 1)).isFalse();
        var secondClaim = repository.claimById(21L, NOW.plus(TIMEOUT)).orElseThrow();
        assertThat(secondClaim.attempts()).isEqualTo(2);
        assertThat(repository.claimRunningTimedOut(NOW.plus(TIMEOUT.multipliedBy(2)), 1))
                .singleElement().satisfies(expired -> assertThat(expired.status()).isEqualTo(AsyncJobStatus.TIMEOUT));
        assertThat(repository.claimRunningTimedOut(NOW.plus(TIMEOUT.multipliedBy(3)), 1)).isEmpty();
    }

    @Test
    void queuedTimeoutBudgetExhaustsAndCancellationIsNeverRevived() {
        var repository = new InMemoryAsyncJobRepository();
        var queued = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 2), 31L,
                AsyncJobRequester.system(), null, NOW);
        repository.insert(queued);
        assertThat(repository.claimQueuedTimedOut(NOW.plus(TIMEOUT), 1)).singleElement().satisfies(job -> {
            assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
            assertThat(job.attempts()).isZero();
            assertThat(job.queuedTimeoutCount()).isOne();
        });
        assertThat(repository.claimQueuedTimedOut(NOW.plus(TIMEOUT.multipliedBy(2)), 1)).singleElement()
                .satisfies(job -> assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT));
        var cancelled = AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 3), 32L,
                AsyncJobRequester.system(), null, NOW);
        cancelled.markRunning(NOW);
        cancelled.requestCancellation(NOW.plusSeconds(1));
        repository.insert(cancelled);
        assertThat(repository.claimRunningTimedOut(NOW.plus(TIMEOUT), 1)).singleElement()
                .satisfies(job -> assertThat(job.status()).isEqualTo(AsyncJobStatus.CANCELLED));
    }

    @Test
    void lateWorkerRescheduleCannotOverwriteARecoveredAttempt() {
        var repository = new InMemoryAsyncJobRepository();
        repository.insert(AsyncJob.create(command(AsyncJobTriggerMode.SCHEDULED, null, true, 3), 41L,
                AsyncJobRequester.system(), null, NOW));
        AsyncJobHandler replacement = new AsyncJobHandler() {
            public String jobType() { return "deferred"; }
            public AsyncJobResult handle(AsyncJob job) { return AsyncJobResult.success(Map.of("owner", "replacement")); }
        };
        AsyncJobHandler original = new AsyncJobHandler() {
            public String jobType() { return "deferred"; }
            public AsyncJobResult handle(AsyncJob job) {
                var replacementWorker = worker(repository, replacement, NOW.plus(TIMEOUT), AsyncHookDispatcher.noop());
                assertThat(replacementWorker.expireRunningJobs(1)).isOne();
                assertThat(replacementWorker.runNext()).isTrue();
                return AsyncJobResult.rescheduleAt(NOW.plusSeconds(3600), Map.of("owner", "stale"));
            }
        };
        assertThat(worker(repository, original, NOW, AsyncHookDispatcher.noop()).runNext()).isTrue();
        var saved = repository.findById(41L).orElseThrow();
        assertThat(saved.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(saved.attempts()).isEqualTo(2);
        assertThat(saved.resultPayload()).containsEntry("owner", "replacement");
    }

    private static SubmitAsyncJobCommand command(AsyncJobTriggerMode mode, Instant due, boolean retryOnTimeout, int maxAttempts) {
        return new SubmitAsyncJobCommand(1L, 2L, "deferred", "generic", "1", Map.of(), maxAttempts,
                null, mode, 0, TIMEOUT, due, retryOnTimeout);
    }
    private static AsyncJobWorker worker(InMemoryAsyncJobRepository repository, AsyncJobHandler handler, Instant now,
            AsyncHookDispatcher dispatcher) {
        return new AsyncJobWorker(repository, List.of(handler), Clock.fixed(now, ZoneOffset.UTC), Duration.ofSeconds(1), dispatcher);
    }
}
