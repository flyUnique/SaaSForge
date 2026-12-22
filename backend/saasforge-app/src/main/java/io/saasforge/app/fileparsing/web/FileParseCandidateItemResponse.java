package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.query.FileParseCandidateItemView;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseCandidateItemResponse(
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
        Instant createdAt,
        Instant updatedAt
) {

    public FileParseCandidateItemResponse {
        candidateItemId = Objects.requireNonNull(candidateItemId, "candidateItemId must not be null");
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        itemCode = requireText(itemCode, "itemCode");
        schemaVersion = requireText(schemaVersion, "schemaVersion");
        state = Objects.requireNonNull(state, "state must not be null");
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    static FileParseCandidateItemResponse from(FileParseCandidateItemView view) {
        Objects.requireNonNull(view, "view must not be null");
        return new FileParseCandidateItemResponse(
                view.candidateItemId(),
                view.requestId(),
                view.resultId(),
                view.groupId(),
                view.itemCode(),
                view.schemaVersion(),
                view.state(),
                view.candidateDigest(),
                view.qualityScore(),
                view.issueCount(),
                view.blockingIssueCount(),
                view.safeSummary(),
                view.versionNo(),
                view.createdAt(),
                view.updatedAt()
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
