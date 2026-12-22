package io.saasforge.fileparsing.port;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseResultSnapshot(
        Long resultId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long profileVersionId,
        String schemaVersion,
        String candidateDigest,
        Integer qualityScore,
        int candidateCount,
        int issueCount,
        int blockingIssueCount,
        Map<String, Object> safeSummary,
        Instant createdAt
) {

    public FileParseResultSnapshot {
        resultId = requireId(resultId, "resultId");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        profileVersionId = requireId(profileVersionId, "profileVersionId");
        schemaVersion = requireText(schemaVersion, "schemaVersion");
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        if (candidateCount < 0) {
            throw new IllegalArgumentException("candidateCount must not be negative");
        }
        if (issueCount < 0) {
            throw new IllegalArgumentException("issueCount must not be negative");
        }
        if (blockingIssueCount < 0) {
            throw new IllegalArgumentException("blockingIssueCount must not be negative");
        }
        if (qualityScore != null && (qualityScore < 0 || qualityScore > 100)) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
