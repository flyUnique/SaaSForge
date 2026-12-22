package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;

import java.util.Map;

public interface AsyncJobWritebackUseCase {

    AsyncJob updateProgress(AsyncJobWritebackContext context, int percent, String description);

    AsyncJob updateStepResult(
            AsyncJobWritebackContext context,
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> safePayload,
            String safeErrorMessage
    );

    AsyncJob writeResult(AsyncJobWritebackCommand command);

    default AsyncJob writeAuthenticatedResult(String bearer, Long jobId, Map<String, Object> payload) {
        throw new UnsupportedOperationException("Authenticated result writeback is unavailable");
    }
}
