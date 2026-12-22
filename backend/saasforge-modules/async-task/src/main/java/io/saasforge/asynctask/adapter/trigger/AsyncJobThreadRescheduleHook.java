package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Uses the outer transaction-aware trigger; notification failure never changes a durable job outcome. */
public final class AsyncJobThreadRescheduleHook implements AsyncJobHook {
    private static final Logger LOG = LoggerFactory.getLogger(AsyncJobThreadRescheduleHook.class);
    private final Supplier<AsyncJobTrigger> trigger;
    private final Supplier<DeferredThreadAsyncJobTrigger> wakeups;
    public AsyncJobThreadRescheduleHook(Supplier<AsyncJobTrigger> trigger, Supplier<DeferredThreadAsyncJobTrigger> wakeups) {
        this.trigger = Objects.requireNonNull(trigger); this.wakeups = Objects.requireNonNull(wakeups);
    }
    @Override public void onRescheduled(AsyncJob job) {
        if (job.triggerMode() != AsyncJobTriggerMode.THREAD) return;
        try { trigger.get().trigger(job); }
        catch (RuntimeException failure) { warn(job, failure); }
    }
    @Override public void onSucceeded(AsyncJob job) { clear(job); }
    @Override public void onFailed(AsyncJob job) { clear(job); }
    @Override public void onCancelled(AsyncJob job) { clear(job); }
    @Override public void onWaitingInput(AsyncJob job) { clear(job); }
    private void clear(AsyncJob job) {
        if (job.triggerMode() != AsyncJobTriggerMode.THREAD) return;
        try { wakeups.get().cancel(job); }
        catch (RuntimeException failure) { warn(job, failure); }
    }
    private static void warn(AsyncJob job, RuntimeException failure) {
        LOG.warn("asyncThreadWakeupNotificationDeferred jobId={} errorType={}", job.jobId(), failure.getClass().getSimpleName());
    }
}
