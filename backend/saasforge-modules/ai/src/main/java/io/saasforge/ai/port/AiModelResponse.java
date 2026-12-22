package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;

public record AiModelResponse(
        String providerRequestId,
        JsonNode output,
        int promptTokens,
        int completionTokens,
        AiStopReason stopReason,
        List<AiToolIntent> toolIntents
) {

    public AiModelResponse(
            String providerRequestId,
            JsonNode output,
            int promptTokens,
            int completionTokens
    ) {
        this(providerRequestId, output, promptTokens, completionTokens, AiStopReason.COMPLETED, List.of());
    }

    public AiModelResponse {
        providerRequestId = providerRequestId == null || providerRequestId.isBlank() ? null : providerRequestId.trim();
        Objects.requireNonNull(output, "output must not be null");
        if (promptTokens < 0 || completionTokens < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
        stopReason = Objects.requireNonNull(stopReason, "stopReason must not be null");
        toolIntents = immutableToolIntents(toolIntents);
    }

    private static List<AiToolIntent> immutableToolIntents(List<AiToolIntent> toolIntents) {
        if (toolIntents == null || toolIntents.isEmpty()) {
            return List.of();
        }
        toolIntents.forEach(intent -> Objects.requireNonNull(intent, "tool intent must not be null"));
        return List.copyOf(toolIntents);
    }
}
