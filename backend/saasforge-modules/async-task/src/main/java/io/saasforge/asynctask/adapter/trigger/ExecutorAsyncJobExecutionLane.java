package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Predicate;

/** Routes matching jobs to an existing bounded executor, with one queued or running command per job. */
public final class ExecutorAsyncJobExecutionLane implements AsyncJobExecutionLane {

    private final Executor executor;
    private final Predicate<AsyncJob> selector;
    private final Set<Long> submitted = ConcurrentHashMap.newKeySet();

    public ExecutorAsyncJobExecutionLane(Executor executor, Predicate<AsyncJob> selector) {
        this.executor = Objects.requireNonNull(executor);
        this.selector = Objects.requireNonNull(selector);
    }

    @Override
    public boolean supports(AsyncJob job) {
        return selector.test(job);
    }

    @Override
    public boolean tryExecute(AsyncJob job, Runnable command) {
        Long jobId = job.jobId();
        if (!submitted.add(jobId)) {
            return false;
        }
        try {
            executor.execute(() -> {
                try {
                    command.run();
                } finally {
                    submitted.remove(jobId);
                }
            });
            return true;
        } catch (RejectedExecutionException rejected) {
            submitted.remove(jobId);
            return false;
        } catch (RuntimeException failure) {
            submitted.remove(jobId);
            throw failure;
        }
    }
}
