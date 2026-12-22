package io.saasforge.dataexchange.application.importing;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CreateImportJobCommand(
        SecurityContext context,
        Long templateVersionId,
        String idempotencyKey
) {

    public CreateImportJobCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(templateVersionId, "templateVersionId must not be null");
        if (templateVersionId <= 0) {
            throw new IllegalArgumentException("templateVersionId must be positive");
        }
        if (idempotencyKey != null && idempotencyKey.isBlank()) {
            idempotencyKey = null;
        }
    }
}
