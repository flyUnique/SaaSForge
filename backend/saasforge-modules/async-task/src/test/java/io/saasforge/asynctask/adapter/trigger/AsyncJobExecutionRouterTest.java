package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncJobExecutionRouterTest {

    @Test
    void routesSupportedJobsToSpecializedLaneAndOthersToDefaultExecutor() {
        List<Runnable> fallbackTasks = new ArrayList<>();
        List<Runnable> specializedTasks = new ArrayList<>();
        AsyncJobExecutionLane lane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("io_job");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                specializedTasks.add(command);
                return true;
            }
        };
        AsyncJobExecutionRouter router = new AsyncJobExecutionRouter(fallbackTasks::add, () -> List.of(lane));
        AtomicInteger executions = new AtomicInteger();

        boolean specializedAccepted = router.tryExecute(job(1L, "io_job"), executions::incrementAndGet);
        boolean fallbackAccepted = router.tryExecute(job(2L, "cpu_job"), executions::incrementAndGet);

        assertThat(specializedAccepted).isTrue();
        assertThat(fallbackAccepted).isTrue();
        assertThat(specializedTasks).hasSize(1);
        assertThat(fallbackTasks).hasSize(1);
        assertThat(executions).hasValue(0);
        specializedTasks.getFirst().run();
        fallbackTasks.getFirst().run();
        assertThat(executions).hasValue(2);
    }

    @Test
    void doesNotFallbackWhenSpecializedLaneDefersDuplicateOrSaturatedJob() {
        List<Runnable> fallbackTasks = new ArrayList<>();
        AsyncJobExecutionLane lane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return true;
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return false;
            }
        };
        AsyncJobExecutionRouter router = new AsyncJobExecutionRouter(fallbackTasks::add, () -> List.of(lane));

        assertThat(router.tryExecute(job(1L, "io_job"), () -> { })).isFalse();
        assertThat(fallbackTasks).isEmpty();
    }

    private static AsyncJob job(Long jobId, String jobType) {
        return AsyncJob.create(
                7L,
                11L,
                jobId,
                jobType,
                "document",
                "doc-" + jobId,
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                null,
                Instant.parse("2026-09-20T00:00:00Z")
        );
    }
}
