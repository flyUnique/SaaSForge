package io.saasforge.fileparsing.application.review;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record RejectFileParseCandidateItemCommand(
        SecurityContext context,
        Long requestId,
        Long candidateItemId,
        long candidateItemVersionNo,
        String candidateDigest,
        String reasonCode,
        String reason
) {

    public RejectFileParseCandidateItemCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        requestId = requireId(requestId, "requestId");
        candidateItemId = requireId(candidateItemId, "candidateItemId");
        if (candidateItemVersionNo < 0) {
            throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
        }
        candidateDigest = requireText(candidateDigest, "candidateDigest");
        reasonCode = requireText(reasonCode, "reasonCode");
        reason = requireText(reason, "reason");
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
