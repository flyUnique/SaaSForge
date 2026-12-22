package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.review.FileParseReviewDecision;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record FileParseReviewSnapshot(
        Long reviewId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long candidateItemId,
        Long profileVersionId,
        FileParseReviewDecision decision,
        Long reviewerId,
        String reviewedCandidate,
        String reviewedCandidateDigest,
        List<String> changedFieldNames,
        String reasonCode,
        String reason,
        String businessResultType,
        String businessResultId,
        String businessResultCode,
        Instant reviewedAt,
        Instant redactedAt
) {

    public FileParseReviewSnapshot {
        reviewId = requireId(reviewId, "reviewId");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        candidateItemId = requireId(candidateItemId, "candidateItemId");
        profileVersionId = requireId(profileVersionId, "profileVersionId");
        decision = Objects.requireNonNull(decision, "decision must not be null");
        reviewerId = requireId(reviewerId, "reviewerId");
        changedFieldNames = changedFieldNames == null ? List.of() : List.copyOf(changedFieldNames);
        reviewedAt = Objects.requireNonNull(reviewedAt, "reviewedAt must not be null");
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }
}
