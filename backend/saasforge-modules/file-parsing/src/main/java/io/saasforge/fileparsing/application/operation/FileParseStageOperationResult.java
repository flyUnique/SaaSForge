package io.saasforge.fileparsing.application.operation;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.util.Objects;

public record FileParseStageOperationResult(
        Long requestId,
        FileParseStageCode stageCode,
        Long asyncJobId,
        AsyncJobStatus asyncJobStatus,
        boolean accepted
) {

    public FileParseStageOperationResult {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        stageCode = Objects.requireNonNull(stageCode, "stageCode must not be null");
        asyncJobId = Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        asyncJobStatus = Objects.requireNonNull(asyncJobStatus, "asyncJobStatus must not be null");
    }
}
