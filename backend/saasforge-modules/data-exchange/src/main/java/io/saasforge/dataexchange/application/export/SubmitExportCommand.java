package io.saasforge.dataexchange.application.export;

import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record SubmitExportCommand(
        SecurityContext context,
        Long templateVersionId,
        String outputFormat,
        Map<String, Object> parameters,
        String idempotencyKey
) {

    public SubmitExportCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(templateVersionId, "templateVersionId must not be null");
        if (templateVersionId <= 0) {
            throw new IllegalArgumentException("templateVersionId must be positive");
        }
        if (outputFormat == null || outputFormat.isBlank()) {
            throw new IllegalArgumentException("outputFormat must not be blank");
        }
        parameters = parameters == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(parameters));
        if (idempotencyKey != null && idempotencyKey.isBlank()) {
            idempotencyKey = null;
        }
    }
}
