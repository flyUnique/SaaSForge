package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

public record AiToolDefinition(
        String code,
        int version,
        String description,
        JsonNode inputSchema
) {

    public AiToolDefinition {
        code = requireText(code, "code");
        if (version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        description = requireText(description, "description");
        inputSchema = Objects.requireNonNull(inputSchema, "inputSchema must not be null").deepCopy();
    }

    @Override
    public JsonNode inputSchema() {
        return inputSchema.deepCopy();
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
