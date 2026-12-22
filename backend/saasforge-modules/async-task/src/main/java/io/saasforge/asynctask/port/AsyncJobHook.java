package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;

public interface AsyncJobHook {

    /** A continuation has been persisted with its next eligible execution time. */
    default void onRescheduled(AsyncJob job) {
    }

    default void onSucceeded(AsyncJob job) {
    }

    default void onFailed(AsyncJob job) {
    }

    default void onWaitingInput(AsyncJob job) {
    }

    default void onRetryScheduled(AsyncJob job) {
    }

    default void onCancelled(AsyncJob job) {
    }
}
