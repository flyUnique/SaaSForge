package io.saasforge.asynctask.core;

public record AsyncJobSchedulerRunSummary(
        int maxJobs,
        int timedOutWaitingInputJobs,
        int timedOutWaitingCallbackJobs,
        int timedOutRunningJobs,
        int timedOutQueuedJobs,
        int dispatchedRunnableJobs,
        int executedRunnableJobs
) {

    public AsyncJobSchedulerRunSummary(int maxJobs, int timedOutWaitingInputJobs,
            int timedOutWaitingCallbackJobs, int timedOutRunningJobs, int timedOutQueuedJobs,
            int executedRunnableJobs) {
        this(maxJobs, timedOutWaitingInputJobs, timedOutWaitingCallbackJobs, timedOutRunningJobs,
                timedOutQueuedJobs, 0, executedRunnableJobs);
    }

    public AsyncJobSchedulerRunSummary(int maxJobs, int timedOutWaitingInputJobs,
            int timedOutWaitingCallbackJobs, int timedOutRunningJobs, int executedRunnableJobs) {
        this(maxJobs, timedOutWaitingInputJobs, timedOutWaitingCallbackJobs, timedOutRunningJobs, 0, 0,
                executedRunnableJobs);
    }

    public AsyncJobSchedulerRunSummary {
        if (maxJobs < 0) {
            throw new IllegalArgumentException("maxJobs must not be negative");
        }
        if (timedOutWaitingInputJobs < 0) {
            throw new IllegalArgumentException("timedOutWaitingInputJobs must not be negative");
        }
        if (timedOutWaitingCallbackJobs < 0) {
            throw new IllegalArgumentException("timedOutWaitingCallbackJobs must not be negative");
        }
        if (timedOutRunningJobs < 0) {
            throw new IllegalArgumentException("timedOutRunningJobs must not be negative");
        }
        if (timedOutQueuedJobs < 0) {
            throw new IllegalArgumentException("timedOutQueuedJobs must not be negative");
        }
        if (dispatchedRunnableJobs < 0) {
            throw new IllegalArgumentException("dispatchedRunnableJobs must not be negative");
        }
        if (executedRunnableJobs < 0) {
            throw new IllegalArgumentException("executedRunnableJobs must not be negative");
        }
        int processedJobs = timedOutWaitingInputJobs
                + timedOutWaitingCallbackJobs
                + timedOutRunningJobs
                + timedOutQueuedJobs
                + dispatchedRunnableJobs
                + executedRunnableJobs;
        if (processedJobs > maxJobs) {
            throw new IllegalArgumentException("processedJobs must not exceed maxJobs");
        }
    }

    public int processedJobs() {
        return timedOutWaitingInputJobs
                + timedOutWaitingCallbackJobs
                + timedOutRunningJobs
                + timedOutQueuedJobs
                + dispatchedRunnableJobs
                + executedRunnableJobs;
    }

    public int remainingCapacity() {
        return maxJobs - processedJobs();
    }
}
