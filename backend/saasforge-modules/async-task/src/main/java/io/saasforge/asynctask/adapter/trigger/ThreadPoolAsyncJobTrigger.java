package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobTrigger;

import java.util.Objects;
import java.util.concurrent.Executor;

public final class ThreadPoolAsyncJobTrigger implements AsyncJobTrigger {

    private final AsyncJobWorker worker;
    private final AsyncJobExecutionRouter executionRouter;

    public ThreadPoolAsyncJobTrigger(AsyncJobWorker worker, Executor executor) {
        this(worker, new AsyncJobExecutionRouter(executor, java.util.List::of));
    }

    public ThreadPoolAsyncJobTrigger(AsyncJobWorker worker, AsyncJobExecutionRouter executionRouter) {
        this.worker = Objects.requireNonNull(worker, "worker must not be null");
        this.executionRouter = Objects.requireNonNull(executionRouter, "executionRouter must not be null");
    }

    @Override
    public boolean supports(AsyncJobTriggerMode mode) {
        return Objects.requireNonNull(mode, "mode must not be null") == AsyncJobTriggerMode.THREAD;
    }

    @Override
    public void trigger(AsyncJob job) {
        if (job.triggerMode() == AsyncJobTriggerMode.THREAD) {
            executionRouter.tryExecute(job, () -> worker.runById(job.jobId()));
        }
    }
}
