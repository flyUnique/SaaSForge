package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.trigger.AsyncJobExecutionRouter;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobHandler;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncJobSchedulerRunSummaryTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-09-03T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void dispatchesSpecializedDueJobsWithoutRunningTheirBlockingHandlerOnScannerThread() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(runnableJob(9001L, clock.instant()));
        AtomicReference<Runnable> dispatched = new AtomicReference<>();
        AsyncJobExecutionLane lane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("runnable_job");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return dispatched.compareAndSet(null, command);
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(
                repository,
                List.of(successHandler("runnable_job")),
                clock,
                Duration.ofMinutes(1)
        );
        AsyncJobExecutionRouter router = new AsyncJobExecutionRouter(Runnable::run, () -> List.of(lane));
        AsyncJobScheduler scheduler = new AsyncJobScheduler(worker, List.of(), router);

        AsyncJobSchedulerRunSummary summary = scheduler.runDueJobsWithSummary(10);

        assertThat(summary.dispatchedRunnableJobs()).isEqualTo(1);
        assertThat(summary.executedRunnableJobs()).isZero();
        assertThat(summary.processedJobs()).isEqualTo(1);
        assertThat(repository.findById(9001L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.PENDING);
        dispatched.get().run();
        assertThat(repository.findById(9001L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void keepsRejectedSpecializedJobsRunnableAndContinuesWithOtherDueJobs() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        repository.insert(job(9001L, "specialized_job", clock.instant()));
        repository.insert(job(9002L, "regular_job", clock.instant()));
        AsyncJobExecutionLane saturatedLane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("specialized_job");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return false;
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(
                repository,
                List.of(successHandler("specialized_job"), successHandler("regular_job")),
                clock,
                Duration.ofMinutes(1)
        );
        AsyncJobScheduler scheduler = new AsyncJobScheduler(
                worker,
                List.of(),
                new AsyncJobExecutionRouter(Runnable::run, () -> List.of(saturatedLane))
        );

        AsyncJobSchedulerRunSummary summary = scheduler.runDueJobsWithSummary(2);

        assertThat(summary.dispatchedRunnableJobs()).isZero();
        assertThat(summary.executedRunnableJobs()).isEqualTo(1);
        assertThat(repository.findById(9001L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.PENDING);
        assertThat(repository.findById(9002L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void scansPastMoreRejectedSpecializedJobsThanTheExecutionBudget() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        for (long jobId = 9001L; jobId <= 9040L; jobId++) {
            repository.insert(job(jobId, "specialized_job", clock.instant()));
        }
        repository.insert(job(9100L, "regular_job", clock.instant()));
        AsyncJobExecutionLane saturatedLane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("specialized_job");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return false;
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(
                repository,
                List.of(successHandler("specialized_job"), successHandler("regular_job")),
                clock,
                Duration.ofMinutes(1)
        );
        AsyncJobScheduler scheduler = new AsyncJobScheduler(
                worker,
                List.of(),
                new AsyncJobExecutionRouter(Runnable::run, () -> List.of(saturatedLane))
        );

        AsyncJobSchedulerRunSummary summary = scheduler.runDueJobsWithSummary(2);

        assertThat(summary.executedRunnableJobs()).isEqualTo(1);
        assertThat(repository.findById(9100L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void rechecksTheQueueHeadWhileContinuingPastADeepSaturatedBacklog() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        for (long jobId = 10_000L; jobId < 10_320L; jobId++) {
            repository.insert(job(jobId, "specialized_job", clock.instant(), 0));
        }
        AsyncJobExecutionLane saturatedLane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("specialized_job");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return false;
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(
                repository,
                List.of(successHandler("specialized_job"), successHandler("regular_job")),
                clock,
                Duration.ofMinutes(1)
        );
        AsyncJobScheduler scheduler = new AsyncJobScheduler(
                worker,
                List.of(),
                new AsyncJobExecutionRouter(Runnable::run, () -> List.of(saturatedLane))
        );

        assertThat(scheduler.runDueJobsWithSummary(1).processedJobs()).isZero();
        for (long jobId = 10_320L; jobId < 10_352L; jobId++) {
            repository.insert(job(jobId, "specialized_job", clock.instant(), 0));
        }
        repository.insert(job(20_000L, "regular_job", clock.instant(), 100));

        AsyncJobSchedulerRunSummary summary = scheduler.runDueJobsWithSummary(1);

        assertThat(summary.executedRunnableJobs()).isEqualTo(1);
        assertThat(repository.findById(20_000L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void revisitsJobsInsertedBeforeThePersistentCursorWhileTheQueueKeepsGrowing() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        for (long jobId = 30_000L; jobId < 30_192L; jobId++) {
            repository.insert(job(jobId, "specialized_job", clock.instant(), 100));
        }
        for (long jobId = 31_000L; jobId < 31_320L; jobId++) {
            repository.insert(job(jobId, "specialized_job", clock.instant(), 10));
        }
        AsyncJobExecutionLane saturatedLane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("specialized_job");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return false;
            }
        };
        AsyncJobWorker worker = new AsyncJobWorker(
                repository,
                List.of(successHandler("specialized_job"), successHandler("regular_job")),
                clock,
                Duration.ofMinutes(1)
        );
        AsyncJobScheduler scheduler = new AsyncJobScheduler(
                worker,
                List.of(),
                new AsyncJobExecutionRouter(Runnable::run, () -> List.of(saturatedLane))
        );

        assertThat(scheduler.runDueJobsWithSummary(1).processedJobs()).isZero();
        repository.insert(job(40_000L, "regular_job", clock.instant(), 50));
        for (int run = 0; run < 4; run++) {
            long firstTailId = 50_000L + (long) run * 256L;
            for (long jobId = firstTailId; jobId < firstTailId + 256L; jobId++) {
                repository.insert(job(jobId, "specialized_job", clock.instant(), 0));
            }
            scheduler.runDueJobsWithSummary(1);
        }

        assertThat(repository.findById(40_000L)).get().extracting(AsyncJob::status)
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void runDueJobsWithSummarySeparatesTimeoutAndRunnableCounts() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        Instant createdAt = clock.instant().minusSeconds(10);
        repository.insert(waitingInputJob(9101L, createdAt));
        repository.insert(waitingCallbackJob(9102L, createdAt));
        repository.insert(runningJob(9103L, createdAt));
        repository.insert(runnableJob(9104L, createdAt));
        AsyncJobWorker worker = new AsyncJobWorker(
                repository,
                List.of(successHandler("runnable_job")),
                clock,
                Duration.ofMinutes(1)
        );
        AsyncJobScheduler scheduler = new AsyncJobScheduler(worker);

        AsyncJobSchedulerRunSummary summary = scheduler.runDueJobsWithSummary(10);

        assertThat(summary.maxJobs()).isEqualTo(10);
        assertThat(summary.timedOutWaitingInputJobs()).isEqualTo(1);
        assertThat(summary.timedOutWaitingCallbackJobs()).isEqualTo(1);
        assertThat(summary.timedOutRunningJobs()).isEqualTo(1);
        assertThat(summary.executedRunnableJobs()).isEqualTo(1);
        assertThat(summary.processedJobs()).isEqualTo(4);
        assertThat(repository.findById(9101L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(repository.findById(9102L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(repository.findById(9103L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(repository.findById(9104L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @Test
    void expiresQueuedJobsWithoutExecutingThemAndPreservesScanBudget() {
        var repository = new InMemoryAsyncJobRepository();
        Instant created = clock.instant().minusSeconds(30);
        AsyncJob pending = AsyncJob.create(1L, 1L, 9201L, "must_not_execute", "task", "pending", Map.of(),
                3, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofSeconds(5), null, created);
        AsyncJob retry = AsyncJob.create(2L, 2L, 9202L, "must_not_execute", "task", "retry", Map.of(),
                3, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofSeconds(5), null, created);
        retry.markRunning(created.plusSeconds(1));
        retry.markWaitingRetry("retry", created.plusSeconds(2), created.plusSeconds(1));
        repository.insert(pending);
        repository.insert(retry);
        repository.insert(runnableJob(9203L, created));
        var scheduler = new AsyncJobScheduler(new AsyncJobWorker(repository, List.of(successHandler("runnable_job")),
                clock, Duration.ofMinutes(1)));

        var first = scheduler.runDueJobsWithSummary(1);
        assertThat(first.processedJobs()).isEqualTo(1);
        assertThat(first.executedRunnableJobs()).isZero();
        assertThat(first.timedOutQueuedJobs()).isEqualTo(1);
        assertThat(first.timedOutRunningJobs()).isZero();
        assertThat(repository.findById(9201L)).get().satisfies(job -> {
            assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
            assertThat(job.attempts()).isZero();
            assertThat(job.startedAt()).isNull();
            assertThat(job.finishedAt()).isEqualTo(clock.instant());
        });
        assertThat(repository.findById(9202L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        var second = scheduler.runDueJobsWithSummary(2);
        assertThat(second.processedJobs()).isEqualTo(2);
        assertThat(second.executedRunnableJobs()).isEqualTo(1);
        assertThat(second.timedOutQueuedJobs()).isEqualTo(1);
        assertThat(repository.findById(9202L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(repository.findById(9203L)).get().extracting(AsyncJob::status).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(scheduler.runDueJobsWithSummary(5).processedJobs()).isZero();
    }

    @Test
    void reconciliationIsBoundedIsolatedAndDoesNotConsumeProcessingBudget() {
        var repository = new InMemoryAsyncJobRepository();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        io.saasforge.asynctask.port.AsyncJobReconciliationContributor failed = limit -> { throw new IllegalStateException("private diagnostic"); };
        io.saasforge.asynctask.port.AsyncJobReconciliationContributor scheduled = limit -> {
            assertThat(limit).isEqualTo(1); calls.incrementAndGet();
            repository.insert(runnableJob(9301L,clock.instant()));
        };
        var scheduler = new AsyncJobScheduler(new AsyncJobWorker(repository,List.of(successHandler("runnable_job")),clock,Duration.ofMinutes(1)),
                List.of(failed,scheduled));
        assertThat(scheduler.runDueJobsWithSummary(0).processedJobs()).isZero();
        assertThat(calls).hasValue(0);
        var result = scheduler.runDueJobsWithSummary(1);
        assertThat(result.executedRunnableJobs()).isEqualTo(1);
        assertThat(result.processedJobs()).isEqualTo(1);
        assertThat(calls).hasValue(1);
    }

    private AsyncJob waitingInputJob(Long jobId, Instant createdAt) {
        return AsyncJob.createWaitingInput(
                new SubmitAsyncJobCommand(
                        1L,
                        1L,
                        "input_job",
                        "document",
                        "doc-input",
                        Map.of(),
                        1,
                        null,
                        AsyncJobTriggerMode.SCHEDULED,
                        0,
                        Duration.ofSeconds(5)
                ),
                jobId,
                AsyncJobRequester.system(),
                "waiting for customer input",
                null,
                createdAt
        );
    }

    private AsyncJob waitingCallbackJob(Long jobId, Instant createdAt) {
        AsyncJob job = AsyncJob.create(
                1L,
                1L,
                jobId,
                "callback_job",
                "document",
                "doc-callback",
                Map.of(),
                1,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofSeconds(5),
                null,
                createdAt
        );
        job.markRunning(createdAt.plusSeconds(1));
        job.markWaitingCallback("waiting for provider callback", Map.of("providerRequestId", "req-1"), createdAt.plusSeconds(2));
        return job;
    }

    private AsyncJob runningJob(Long jobId, Instant createdAt) {
        AsyncJob job = AsyncJob.create(
                1L,
                1L,
                jobId,
                "running_job",
                "document",
                "doc-running",
                Map.of(),
                1,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofSeconds(5),
                null,
                createdAt
        );
        job.markRunning(createdAt.plusSeconds(1));
        return job;
    }

    private AsyncJob runnableJob(Long jobId, Instant createdAt) {
        return job(jobId, "runnable_job", createdAt);
    }

    private AsyncJob job(Long jobId, String jobType, Instant createdAt) {
        return job(jobId, jobType, createdAt, 0);
    }

    private AsyncJob job(Long jobId, String jobType, Instant createdAt, int priority) {
        return AsyncJob.create(
                1L,
                1L,
                jobId,
                jobType,
                "document",
                "doc-runnable",
                Map.of(),
                1,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                priority,
                null,
                null,
                createdAt
        );
    }

    private static AsyncJobHandler successHandler(String jobType) {
        return new AsyncJobHandler() {
            @Override
            public String jobType() {
                return jobType;
            }

            @Override
            public AsyncJobResult handle(AsyncJob job) {
                return AsyncJobResult.success(Map.of("processed", true));
            }
        };
    }
}
