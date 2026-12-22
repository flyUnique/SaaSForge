package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;

/** Capability-owned validation of a persisted task before a manual retry is accepted. */
@FunctionalInterface
public interface AsyncJobRetryGuard {
    void requireRetryable(AsyncJob job);
}
