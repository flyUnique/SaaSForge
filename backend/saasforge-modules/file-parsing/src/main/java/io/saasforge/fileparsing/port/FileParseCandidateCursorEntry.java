package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseCandidateCursorEntry(
        Long requestId,
        Long candidateItemId,
        String profileCode,
        String bizType,
        String bizId,
        String inputFileCode,
        FileParseRequestStatus requestStatus,
        Map<String, Object> requestSafeSummary,
        FileParseCandidateItemState candidateState,
        String candidateDigest,
        Integer qualityScore,
        int issueCount,
        int blockingIssueCount,
        Map<String, Object> candidateSafeSummary,
        long versionNo,
        Instant createdAt,
        Instant updatedAt
) {
    public FileParseCandidateCursorEntry {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        candidateItemId = Objects.requireNonNull(candidateItemId, "candidateItemId must not be null");
        profileCode = requireText(profileCode, "profileCode");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        inputFileCode = requireText(inputFileCode, "inputFileCode");
        requestStatus = Objects.requireNonNull(requestStatus, "requestStatus must not be null");
        candidateState = Objects.requireNonNull(candidateState, "candidateState must not be null");
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        requestSafeSummary = requestSafeSummary == null ? Map.of() : Map.copyOf(requestSafeSummary);
        candidateSafeSummary = candidateSafeSummary == null ? Map.of() : Map.copyOf(candidateSafeSummary);
        if (issueCount < 0 || blockingIssueCount < 0 || versionNo < 0) {
            throw new IllegalArgumentException("candidate counts and versionNo must not be negative");
        }
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
