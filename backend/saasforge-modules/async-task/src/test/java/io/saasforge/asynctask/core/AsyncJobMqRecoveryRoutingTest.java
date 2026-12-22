package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.asynctask.port.AsyncJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncJobMqRecoveryRoutingTest {

    private static final Instant NOW = Instant.parse("2026-11-05T08:00:00Z");

    @Test
    void scannerRepublishesMqJobsWithoutExecutingTheirHandlerLocally() {
        var repository = new InMemoryAsyncJobRepository();
        AsyncJob job = job(AsyncJobTriggerMode.MQ);
        repository.insert(job);
        List<AsyncJob> published = new ArrayList<>();
        AtomicInteger executions = new AtomicInteger();
        runner(repository, published::add, executions).run(context -> {
            assertThat(context).hasNotFailed();
            var summary = context.getBean(AsyncJobScheduler.class).runDueJobsWithSummary(5);
            assertThat(executions).hasValue(0);
            assertThat(published).extracting(AsyncJob::jobId).containsExactly(job.jobId());
            assertThat(repository.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(summary.dispatchedRunnableJobs()).isOne();
            assertThat(summary.executedRunnableJobs()).isZero();
        });
    }

    @Test
    void publicationFailureRetainsRunnableJobAndDoesNotFallBackToLocalExecution() {
        var repository = new InMemoryAsyncJobRepository();
        repository.insert(job(AsyncJobTriggerMode.MQ));
        AtomicInteger executions = new AtomicInteger();
        runner(repository, job -> { throw new IllegalStateException("publication unavailable"); }, executions)
                .run(context -> {
                    var summary = context.getBean(AsyncJobScheduler.class).runDueJobsWithSummary(5);
                    assertThat(executions).hasValue(0);
                    assertThat(summary.processedJobs()).isZero();
                    assertThat(repository.findById(9001L).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
                    assertThat(repository.findById(9001L).orElseThrow().attempts()).isZero();
                });
    }

    @Test
    void ordinaryThreadJobStillRunsThroughTheExistingWorker() {
        var repository = new InMemoryAsyncJobRepository();
        repository.insert(job(AsyncJobTriggerMode.THREAD));
        List<AsyncJob> published = new ArrayList<>();
        AtomicInteger executions = new AtomicInteger();
        runner(repository, published::add, executions).run(context -> {
            context.getBean(AsyncJobScheduler.class).runDueJobsWithSummary(5);
            assertThat(executions).hasValue(1);
            assertThat(published).isEmpty();
            assertThat(repository.findById(9001L).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        });
    }

    @Test
    void unconsumedMqHeadCannotStarveThreadWorkWithASingleJobBudget() {
        var repository = new InMemoryAsyncJobRepository();
        repository.insert(job(AsyncJobTriggerMode.MQ));
        repository.insert(AsyncJob.create(1L, 11L, 9002L, "delivery-fixture", "technical", "case-2",
                Map.of(), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-routing", NOW));
        List<AsyncJob> published = new ArrayList<>();
        AtomicInteger executions = new AtomicInteger();
        runner(repository, published::add, executions).run(context -> {
            for (int index = 0; index < 4; index++) {
                context.getBean(AsyncJobScheduler.class).runDueJobsWithSummary(1);
            }
            assertThat(executions).hasValue(1);
            assertThat(repository.findById(9001L).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(repository.findById(9002L).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        });
    }

    @Test
    void newlyDueHighPriorityMqWorkIsSignalledWhileTheTailKeepsGrowing() {
        var repository = new InMemoryAsyncJobRepository();
        for (long id = 1; id <= 320; id++) {
            repository.insert(mqJob(id, 0));
        }
        List<AsyncJob> published = new ArrayList<>();
        runner(repository, published::add, new AtomicInteger()).run(context -> {
            var scheduler = context.getBean(AsyncJobScheduler.class);
            scheduler.runDueJobsWithSummary(5);
            repository.insert(mqJob(9999L, 10));
            for (int iteration = 0; iteration < 4; iteration++) {
                for (long id = 1000 + iteration * 256L; id < 1256 + iteration * 256L; id++) {
                    repository.insert(mqJob(id, 0));
                }
                scheduler.runDueJobsWithSummary(5);
            }
            assertThat(published).extracting(AsyncJob::jobId).contains(9999L);
        });
    }

    private AsyncJob mqJob(long id, int priority) {
        return AsyncJob.create(1L, 11L, id, "delivery-fixture", "technical", "case-" + id, Map.of(),
                3, null, AsyncJobTriggerMode.MQ, priority, null, "trace-routing", NOW);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {50, 100})
    void mqHeadRewindAndForwardAllMakeProgressAcrossPagesWhileTheQueueGrows(int highPriorityRows) {
        var repository = new InMemoryAsyncJobRepository();
        for (long id = 1; id <= 320; id++) { repository.insert(mqJob(id, id <= highPriorityRows ? 20 : 0)); }
        repository.insert(AsyncJob.create(1L, 11L, 321L, "delivery-fixture", "technical", "deep-thread", Map.of(),
                3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-routing", NOW));
        List<AsyncJob> published = new ArrayList<>();
        AtomicInteger executions = new AtomicInteger();
        runner(repository, published::add, executions).run(context -> {
            var scheduler = context.getBean(AsyncJobScheduler.class);
            for (int index = 0; index < 160; index++) { scheduler.runDueJobsWithSummary(5); }
            assertThat(published).extracting(AsyncJob::jobId).contains(150L);
            assertThat(executions).hasValue(0);
            // Inside the head or a rewind page, and before the persistent forward cursor.
            repository.insert(mqJob(9999L, 10));
            for (int iteration = 0; iteration < 400; iteration++) {
                for (long id = 10000 + iteration * 32L; id < 10032 + iteration * 32L; id++) {
                    repository.insert(mqJob(id, 0));
                }
                assertThat(scheduler.runDueJobsWithSummary(5).processedJobs()).isLessThanOrEqualTo(5);
                if (executions.get() == 1 && published.stream().anyMatch(job -> job.jobId() == 9999L)) { break; }
            }
            assertThat(executions).hasValue(1);
            assertThat(published).extracting(AsyncJob::jobId).contains(320L, 9999L);
        });
    }

    private ApplicationContextRunner runner(InMemoryAsyncJobRepository repository,
            AsyncJobMessagePublisher publisher, AtomicInteger executions) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class))
                .withBean(AsyncJobRepository.class, () -> repository)
                .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC))
                .withBean(AsyncJobMessagePublisher.class, () -> publisher)
                .withBean(AsyncJobHandler.class, () -> new AsyncJobHandler() {
                    @Override public String jobType() { return "delivery-fixture"; }
                    @Override public AsyncJobResult handle(AsyncJob job) {
                        executions.incrementAndGet();
                        return AsyncJobResult.success(Map.of());
                    }
                });
    }

    private AsyncJob job(AsyncJobTriggerMode mode) {
        return AsyncJob.create(1L, 11L, 9001L, "delivery-fixture", "technical", "case-1", Map.of(),
                3, null, mode, 0, null, "trace-routing", NOW);
    }
}
