package io.saasforge.fileparsing.application.query;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseSensitiveCandidateItemView(
        Long candidateItemId,
        Long requestId,
        Long resultId,
        Long groupId,
        String itemCode,
        String schemaVersion,
        FileParseCandidateItemState state,
        String candidateDigest,
        Integer qualityScore,
        int issueCount,
        int blockingIssueCount,
        Map<String, Object> safeSummary,
        long versionNo,
        JsonNode candidate,
        Instant createdAt,
        Instant updatedAt
) {

    public FileParseSensitiveCandidateItemView {
        candidateItemId = Objects.requireNonNull(candidateItemId, "candidateItemId must not be null");
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        itemCode = requireText(itemCode, "itemCode");
        schemaVersion = requireText(schemaVersion, "schemaVersion");
        state = Objects.requireNonNull(state, "state must not be null");
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        if (issueCount < 0 || blockingIssueCount < 0 || versionNo < 0) {
            throw new IllegalArgumentException("candidate counts and versionNo must not be negative");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        candidate = Objects.requireNonNull(candidate, "candidate must not be null").deepCopy();
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    @Override
    public JsonNode candidate() {
        return candidate.deepCopy();
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
