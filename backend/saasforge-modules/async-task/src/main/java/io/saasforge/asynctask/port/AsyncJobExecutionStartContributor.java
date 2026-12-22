package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;

/** Establishes execution resources for a claimed attempt before its business handler starts. */
@FunctionalInterface
public interface AsyncJobExecutionStartContributor {
    /** Returns false when the claimed attempt no longer has execution authority. */
    boolean prepare(AsyncJob job);
}
