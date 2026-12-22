package io.saasforge.fileparsing.application.review;

import java.util.Objects;

public record DeleteFileParseCandidateItemCommand(
        Long requestId,
        Long candidateItemId,
        long candidateItemVersionNo,
        String candidateDigest
) {

    public DeleteFileParseCandidateItemCommand {
        requestId = requireId(requestId, "requestId");
        candidateItemId = requireId(candidateItemId, "candidateItemId");
        if (candidateItemVersionNo < 0) {
            throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
        }
        candidateDigest = requireText(candidateDigest, "candidateDigest");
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
