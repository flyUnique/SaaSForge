package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/** The message list is the authoritative input for every model protocol. */
public record AiModelRequest(
        String modelProfileCode,
        String modelName,
        List<AiMessage> messages,
        double temperature,
        int maxOutputTokens,
        Duration timeout,
        JsonNode responseSchema,
        List<AiToolDefinition> tools,
        AiToolChoiceMode toolChoiceMode,
        AiModelInvocationContext invocationContext
) {
    public AiModelRequest {
        modelProfileCode = requireText(modelProfileCode, "modelProfileCode");
        modelName = requireText(modelName, "modelName");
        messages = List.copyOf(Objects.requireNonNull(messages, "messages must not be null"));
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("messages must not be empty");
        }
        if (!Double.isFinite(temperature) || temperature < 0 || temperature > 2) {
            throw new IllegalArgumentException("temperature must be finite and between 0 and 2");
        }
        if (maxOutputTokens < 1) {
            throw new IllegalArgumentException("maxOutputTokens must be at least 1");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        responseSchema = responseSchema == null ? null : responseSchema.deepCopy();
        tools = List.copyOf(Objects.requireNonNull(tools, "tools must not be null"));
        Objects.requireNonNull(toolChoiceMode, "toolChoiceMode must not be null");
    }

    @Override
    public JsonNode responseSchema() {
        return responseSchema == null ? null : responseSchema.deepCopy();
    }

    public AiModelRequest withAttempt(io.saasforge.common.http.ProviderHttpCredentials.Attempt attempt) {
        var context = Objects.requireNonNull(invocationContext);
        return new AiModelRequest(modelProfileCode, modelName, messages, temperature, maxOutputTokens, timeout,
                responseSchema, tools, toolChoiceMode,
                new AiModelInvocationContext(context.sourceAppId(), context.tenantId(), context.traceId(), attempt));
    }

    public boolean requiresNativeToolCalling() {
        return toolChoiceMode != AiToolChoiceMode.NONE
                || !tools.isEmpty()
                || messages.stream().anyMatch(message -> message.role() == AiMessageRole.TOOL);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
