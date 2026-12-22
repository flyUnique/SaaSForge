package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.review.DeleteFileParseCandidateItemCommand;

import java.util.Objects;

public record DeleteFileParseCandidateItemRequest(
        Long candidateItemVersionNo,
        String candidateDigest
) {

    public DeleteFileParseCandidateItemRequest {
        candidateItemVersionNo = Objects.requireNonNull(
                candidateItemVersionNo,
                "candidateItemVersionNo must not be null"
        );
        if (candidateItemVersionNo < 0) {
            throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
        }
        candidateDigest = requireText(candidateDigest, "candidateDigest");
    }

    DeleteFileParseCandidateItemCommand toCommand(Long requestId, Long candidateItemId) {
        return new DeleteFileParseCandidateItemCommand(
                requestId,
                candidateItemId,
                candidateItemVersionNo,
                candidateDigest
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
