package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import java.util.Objects;

public interface AsyncJobTrigger {

    boolean supports(AsyncJobTriggerMode mode);

    void trigger(AsyncJob job);

    /** Transactional preparation only; no SDK I/O or asynchronous execution. */
    default void prepare(io.saasforge.asynctask.core.AsyncJobAdmission admission) { }


    default void requireSupported(AsyncJobTriggerMode mode) {
        requireSupported(this, mode);
    }

    static void requireSupported(AsyncJobTrigger trigger, AsyncJobTriggerMode mode) {
        if (!Objects.requireNonNull(trigger, "trigger must not be null")
                .supports(Objects.requireNonNull(mode, "mode must not be null"))) {
            throw new IllegalStateException("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE: " + mode);
        }
    }

    /** Scheduled jobs are claimed by the polling worker. */
    static AsyncJobTrigger scheduled() {
        return deferred(AsyncJobTriggerMode.SCHEDULED);
    }

    /** Manual jobs are executed only through an explicit worker invocation. */
    static AsyncJobTrigger manual() {
        return deferred(AsyncJobTriggerMode.MANUAL);
    }

    private static AsyncJobTrigger deferred(AsyncJobTriggerMode supported) {
        return new AsyncJobTrigger() {
            @Override
            public boolean supports(AsyncJobTriggerMode mode) {
                return supported == Objects.requireNonNull(mode, "mode must not be null");
            }

            @Override
            public void trigger(AsyncJob job) {
                requireSupported(Objects.requireNonNull(job, "job must not be null").triggerMode());
            }
        };
    }
}
