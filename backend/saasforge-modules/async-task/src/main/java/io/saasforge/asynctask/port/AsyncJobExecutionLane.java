package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;

/**
 * Selects and executes jobs that need a dedicated local execution policy.
 * Implementations must leave a rejected job durable and runnable so a later scan can dispatch it again.
 */
public interface AsyncJobExecutionLane {

    boolean supports(AsyncJob job);

    boolean tryExecute(AsyncJob job, Runnable command);
}
