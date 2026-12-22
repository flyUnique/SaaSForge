package io.saasforge.fileparsing.application.review;

import tools.jackson.databind.JsonNode;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record AcceptFileParseCandidateItemCommand(
        SecurityContext context,
        Long requestId,
        Long candidateItemId,
        long candidateItemVersionNo,
        String candidateDigest,
        JsonNode reviewedCandidate
) {

    public AcceptFileParseCandidateItemCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        requestId = requireId(requestId, "requestId");
        candidateItemId = requireId(candidateItemId, "candidateItemId");
        if (candidateItemVersionNo < 0) {
            throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
        }
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        reviewedCandidate = Objects.requireNonNull(
                reviewedCandidate,
                "reviewedCandidate must not be null"
        ).deepCopy();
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
