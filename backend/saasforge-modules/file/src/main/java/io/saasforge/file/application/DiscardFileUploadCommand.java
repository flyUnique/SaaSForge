package io.saasforge.file.application;

import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Withdraw only the caller's own upload under a business policy that explicitly permits DELETE. */
public record DiscardFileUploadCommand(SecurityContext context, String fileCode, String bizType, String bizId) {
    public DiscardFileUploadCommand {
        Objects.requireNonNull(context);
        if (fileCode == null || fileCode.isBlank() || bizType == null || bizType.isBlank() || bizId == null || bizId.isBlank()) {
            throw new FileValidationException("file reference is required");
        }
    }
}
