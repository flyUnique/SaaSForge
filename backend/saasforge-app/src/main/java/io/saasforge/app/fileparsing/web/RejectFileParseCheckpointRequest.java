package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.checkpoint.RejectFileParseCheckpointCommand;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record RejectFileParseCheckpointRequest(
        Long checkpointId,
        Long checkpointVersionNo,
        String reasonCode,
        String reason
) {

    RejectFileParseCheckpointCommand toCommand(SecurityContext context, Long requestId) {
        return new RejectFileParseCheckpointCommand(
                Objects.requireNonNull(context, "context must not be null"),
                requestId,
                checkpointId,
                requireCheckpointVersionNo(),
                reasonCode,
                reason
        );
    }

    private long requireCheckpointVersionNo() {
        if (checkpointVersionNo == null) {
            throw new IllegalArgumentException("checkpointVersionNo must not be null");
        }
        return checkpointVersionNo;
    }
}
