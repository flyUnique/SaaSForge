package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded one-shot hints; the existing router and durable worker claim own all execution decisions. */
public final class DeferredThreadAsyncJobTrigger implements AsyncJobTrigger, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(DeferredThreadAsyncJobTrigger.class);
    private final AsyncJobTrigger delegate;
    private final ScheduledExecutorService timer;
    private final Clock clock;
    private final int capacity;
    private final Map<Long, Registration> pending = new HashMap<>();
    private boolean closed;

    public DeferredThreadAsyncJobTrigger(AsyncJobTrigger delegate, ScheduledExecutorService timer, Clock clock, int capacity) {
        this.delegate = Objects.requireNonNull(delegate);
        this.timer = Objects.requireNonNull(timer);
        this.clock = Objects.requireNonNull(clock);
        if (capacity < 1) throw new IllegalArgumentException("wakeup capacity must be positive");
        this.capacity = capacity;
    }

    @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }

    @Override public void trigger(AsyncJob job) {
        Objects.requireNonNull(job);
        if (!supports(job.triggerMode())) return;
        if (job.status() != AsyncJobStatus.PENDING && job.status() != AsyncJobStatus.WAITING_RETRY) {
            cancel(job); return;
        }
        synchronized (pending) {
            if (closed) return;
            var previous = pending.get(job.jobId());
            if (previous != null && previous.version > job.versionNo()) return;
            if (job.nextRunAt().isAfter(clock.instant())) {
                if (previous != null && previous.version == job.versionNo() && previous.due.equals(job.nextRunAt())) return;
                remove(previous);
                if (pending.size() >= capacity) {
                    LOG.warn("asyncThreadWakeupCapacityReached jobId={}", job.jobId());
                    return;
                }
                var registration = new Registration(job);
                pending.put(job.jobId(), registration);
                try {
                    registration.future = timer.schedule(() -> wake(registration),
                            Math.max(0, Duration.between(clock.instant(), registration.due).toNanos()), TimeUnit.NANOSECONDS);
                    if (pending.get(job.jobId()) != registration) registration.future.cancel(false);
                } catch (RuntimeException failure) {
                    remove(registration);
                    warn(job, failure);
                }
                return;
            }
            remove(previous);
        }
        dispatch(job);
    }

    private void wake(Registration registration) {
        synchronized (pending) {
            if (pending.get(registration.job.jobId()) != registration) return;
            pending.remove(registration.job.jobId());
        }
        // Rechecking the clock also handles a wall-clock correction after timer registration.
        trigger(registration.job);
    }

    public void cancel(AsyncJob job) {
        synchronized (pending) {
            var current = pending.get(job.jobId());
            if (current != null && current.version <= job.versionNo()) remove(current);
        }
    }

    private void remove(Registration registration) {
        if (registration == null || !pending.remove(registration.job.jobId(), registration)) return;
        if (registration.future != null) registration.future.cancel(false);
    }

    private void dispatch(AsyncJob job) {
        try { delegate.trigger(job); }
        catch (RuntimeException failure) { warn(job, failure); }
    }

    private static void warn(AsyncJob job, RuntimeException failure) {
        LOG.warn("asyncThreadWakeupDeferredToScanner jobId={} errorType={}", job.jobId(), failure.getClass().getSimpleName());
    }

    @Override public void close() {
        synchronized (pending) {
            closed = true;
            for (var registration : java.util.List.copyOf(pending.values())) remove(registration);
        }
    }

    private static final class Registration {
        final AsyncJob job;
        final long version;
        final Instant due;
        ScheduledFuture<?> future;
        Registration(AsyncJob job) { this.job = job; version = job.versionNo(); due = job.nextRunAt(); }
    }
}
