package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;

import java.util.Objects;

public record SubmitFileParseRequestResult(
        Long requestId,
        Long asyncJobId,
        Long profileVersionId,
        FileParseRequestStatus status,
        boolean reusedExisting
) {

    public SubmitFileParseRequestResult {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        asyncJobId = Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        profileVersionId = Objects.requireNonNull(profileVersionId, "profileVersionId must not be null");
        status = Objects.requireNonNull(status, "status must not be null");
    }
}
