package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;

import java.util.Map;
import java.util.Objects;

public record FileParsePipelineResult(
        Long requestId,
        Long resultId,
        String candidateDigest,
        int qualityScore,
        int issueCount,
        Map<String, Object> safeSummary,
        FileParseRequestStatus requestStatus,
        int completedStageCount,
        Long checkpointId
) {

    public FileParsePipelineResult(
            Long requestId,
            Long resultId,
            String candidateDigest,
            int qualityScore,
            int issueCount,
            Map<String, Object> safeSummary
    ) {
        this(requestId, resultId, candidateDigest, qualityScore, issueCount, safeSummary,
                FileParseRequestStatus.CANDIDATE_READY, 0, null);
    }

    public FileParsePipelineResult {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        requestStatus = Objects.requireNonNull(requestStatus, "requestStatus must not be null");
        if (resultId == null && requestStatus != FileParseRequestStatus.WAITING_CONFIRMATION) {
            throw new IllegalArgumentException("resultId must not be null outside waiting confirmation");
        }
        if (candidateDigest == null || candidateDigest.isBlank()) {
            if (requestStatus != FileParseRequestStatus.WAITING_CONFIRMATION) {
                throw new IllegalArgumentException("candidateDigest must not be blank");
            }
            candidateDigest = "waiting-confirmation";
        }
        if (qualityScore < 0 || qualityScore > 100) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
        if (issueCount < 0) {
            throw new IllegalArgumentException("issueCount must not be negative");
        }
        if (completedStageCount < 0) {
            throw new IllegalArgumentException("completedStageCount must not be negative");
        }
        if (requestStatus == FileParseRequestStatus.WAITING_CONFIRMATION
                && (checkpointId == null || checkpointId < 1)) {
            throw new IllegalArgumentException("checkpointId must be positive while waiting confirmation");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
    }

    public static FileParsePipelineResult waitingForConfirmation(
            Long requestId,
            Long checkpointId,
            int completedStageCount,
            Map<String, Object> safeSummary
    ) {
        return new FileParsePipelineResult(
                requestId,
                null,
                "waiting-confirmation",
                0,
                0,
                safeSummary,
                FileParseRequestStatus.WAITING_CONFIRMATION,
                completedStageCount,
                checkpointId
        );
    }
}
