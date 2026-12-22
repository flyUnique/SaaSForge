package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStep;

import java.util.List;

public interface AsyncJobWaitingCallbackPreparationCoordinator {

    AsyncJob prepare(
            Long tenantId,
            Long jobId,
            int claimedAttempt,
            AsyncJobResult preparedWaitingResult,
            List<AsyncJobStep> handlerSteps
    );
}
