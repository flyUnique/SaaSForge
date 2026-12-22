package io.saasforge.externalautomation.port;

import io.saasforge.asynctask.core.AsyncJob;

public interface ExternalAutomationInvocationPort {

    ExternalAutomationInvocationOutcome invoke(
            AsyncJob job,
            ExternalAutomationExecutionRequest request
    );
}
