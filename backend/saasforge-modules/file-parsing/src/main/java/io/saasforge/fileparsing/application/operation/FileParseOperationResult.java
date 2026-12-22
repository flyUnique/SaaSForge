package io.saasforge.fileparsing.application.operation;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;

import java.util.Objects;

public record FileParseOperationResult(
        Long requestId,
        FileParseRequestStatus status,
        Long asyncJobId,
        AsyncJobStatus asyncJobStatus,
        boolean retryEligible,
        boolean cancelEligible
) {

    public FileParseOperationResult {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        status = Objects.requireNonNull(status, "status must not be null");
        asyncJobId = Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        asyncJobStatus = Objects.requireNonNull(asyncJobStatus, "asyncJobStatus must not be null");
    }
}
