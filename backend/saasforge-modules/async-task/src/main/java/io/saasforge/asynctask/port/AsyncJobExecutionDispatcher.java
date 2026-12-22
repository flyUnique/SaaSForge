package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;

/** Routes durable jobs to either a specialized execution lane or the default executor. */
public interface AsyncJobExecutionDispatcher {

    boolean supportsSpecializedExecution(AsyncJob job);

    boolean tryExecute(AsyncJob job, Runnable command);
}
