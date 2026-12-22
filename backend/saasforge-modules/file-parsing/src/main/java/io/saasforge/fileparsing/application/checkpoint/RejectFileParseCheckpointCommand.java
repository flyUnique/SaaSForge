package io.saasforge.fileparsing.application.checkpoint;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record RejectFileParseCheckpointCommand(
        SecurityContext context,
        Long requestId,
        Long checkpointId,
        long checkpointVersionNo,
        String reasonCode,
        String reason
) {

    public RejectFileParseCheckpointCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        requestId = requireId(requestId, "requestId");
        checkpointId = requireId(checkpointId, "checkpointId");
        if (checkpointVersionNo < 0) {
            throw new IllegalArgumentException("checkpointVersionNo must not be negative");
        }
        reasonCode = requireText(reasonCode, "reasonCode");
        reason = requireText(reason, "reason");
    }

    private static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
