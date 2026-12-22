package io.saasforge.app.fileparsing.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record AcceptFileParseCandidateItemReviewRequest(
        Long candidateItemVersionNo,
        String candidateDigest,
        JsonNode reviewedCandidate
) {

    public AcceptFileParseCandidateItemReviewRequest {
        candidateItemVersionNo = Objects.requireNonNull(
                candidateItemVersionNo,
                "candidateItemVersionNo must not be null"
        );
        if (candidateItemVersionNo < 0) {
            throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
        }
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        reviewedCandidate = Objects.requireNonNull(
                reviewedCandidate,
                "reviewedCandidate must not be null"
        ).deepCopy();
    }

    AcceptFileParseCandidateItemCommand toCommand(
            SecurityContext context,
            Long requestId,
            Long candidateItemId
    ) {
        return new AcceptFileParseCandidateItemCommand(
                context,
                requestId,
                candidateItemId,
                candidateItemVersionNo,
                candidateDigest,
                reviewedCandidate
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
