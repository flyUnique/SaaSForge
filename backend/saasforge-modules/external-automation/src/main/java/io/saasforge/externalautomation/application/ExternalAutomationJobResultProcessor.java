package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;

/** Maps a validated automation result onto one business async-job type. */
public interface ExternalAutomationJobResultProcessor {

    String jobType();

    AsyncJobResult process(AsyncJob job, ExternalAutomationExecutionResult result);
}
