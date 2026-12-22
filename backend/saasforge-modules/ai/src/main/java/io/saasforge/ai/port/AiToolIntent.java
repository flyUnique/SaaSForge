package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

public record AiToolIntent(
        String code,
        int version,
        JsonNode arguments
) {

    public AiToolIntent {
        code = requireText(code, "code");
        if (version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        arguments = Objects.requireNonNull(arguments, "arguments must not be null").deepCopy();
    }

    @Override
    public JsonNode arguments() {
        return arguments.deepCopy();
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
