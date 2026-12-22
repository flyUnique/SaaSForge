package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.review.RejectFileParseCandidateItemCommand;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record RejectFileParseCandidateItemReviewRequest(
        Long candidateItemVersionNo,
        String candidateDigest,
        String reasonCode,
        String reason
) {

    public RejectFileParseCandidateItemReviewRequest {
        candidateItemVersionNo = Objects.requireNonNull(
                candidateItemVersionNo,
                "candidateItemVersionNo must not be null"
        );
        if (candidateItemVersionNo < 0) {
            throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
        }
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        reasonCode = requireText(reasonCode, "reasonCode");
        reason = requireText(reason, "reason");
    }

    RejectFileParseCandidateItemCommand toCommand(
            SecurityContext context,
            Long requestId,
            Long candidateItemId
    ) {
        return new RejectFileParseCandidateItemCommand(
                context,
                requestId,
                candidateItemId,
                candidateItemVersionNo,
                candidateDigest,
                reasonCode,
                reason
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
