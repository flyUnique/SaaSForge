package io.saasforge.fileparsing.port;

import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Objects;

public record FileParseMultimodalAiResult(
        Long invocationId,
        String providerRequestId,
        JsonNode output,
        boolean idempotent,
        int promptTokens,
        int completionTokens,
        Map<String, Object> safeMetrics,
        JsonNode rawResponsePayload
) {

    public FileParseMultimodalAiResult {
        if (invocationId == null || invocationId < 1L) {
            throw new IllegalArgumentException("invocationId must be positive");
        }
        providerRequestId = normalize(providerRequestId);
        output = Objects.requireNonNull(output, "output must not be null").deepCopy();
        if (promptTokens < 0 || completionTokens < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
        safeMetrics = safeMetrics == null ? Map.of() : Map.copyOf(safeMetrics);
        rawResponsePayload = Objects.requireNonNull(rawResponsePayload, "rawResponsePayload must not be null").deepCopy();
        if (!rawResponsePayload.isObject()) {
            throw new IllegalArgumentException("rawResponsePayload must be a JSON object");
        }
    }

    @Override
    public JsonNode output() {
        return output.deepCopy();
    }

    @Override
    public JsonNode rawResponsePayload() {
        return rawResponsePayload.deepCopy();
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
