package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolDefinition;
import io.saasforge.security.SecurityContext;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record ExecuteGovernedModelTurnCommand(
        SecurityContext context,
        String modelProfileCode,
        List<AiMessage> messages,
        JsonNode responseJsonSchema,
        List<AiToolDefinition> tools,
        AiToolChoiceMode toolChoiceMode,
        double temperature,
        int maxOutputTokens,
        String bizType,
        String bizId,
        String idempotencyKey,
        Duration requestTimeout,
        JsonNode ownerSnapshot
) {

    public ExecuteGovernedModelTurnCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        modelProfileCode = requireText(modelProfileCode, "modelProfileCode");
        messages = immutableMessages(messages);
        responseJsonSchema = Objects.requireNonNull(responseJsonSchema, "responseJsonSchema must not be null").deepCopy();
        tools = immutableTools(tools);
        toolChoiceMode = toolChoiceMode == null ? AiToolChoiceMode.NONE : toolChoiceMode;
        if (temperature < 0 || temperature > 2) {
            throw new IllegalArgumentException("temperature must be between 0 and 2");
        }
        if (maxOutputTokens < 1) {
            throw new IllegalArgumentException("maxOutputTokens must be at least 1");
        }
        bizType = normalize(bizType);
        bizId = normalize(bizId);
        if ((bizType == null) != (bizId == null)) {
            throw new IllegalArgumentException("bizType and bizId must be supplied together");
        }
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        if (requestTimeout != null && (requestTimeout.isZero() || requestTimeout.isNegative())) {
            throw new IllegalArgumentException("requestTimeout must be positive when supplied");
        }
        if (ownerSnapshot != null) {
            if (bizType == null || !ownerSnapshot.isObject() || ownerSnapshot.isEmpty()
                    || toolChoiceMode != AiToolChoiceMode.NONE || !tools.isEmpty()) {
                throw new IllegalArgumentException("Owned governed execution requires a final-only business reference");
            }
            ownerSnapshot = ownerSnapshot.deepCopy();
        }
    }

    public ExecuteGovernedModelTurnCommand(SecurityContext context, String modelProfileCode, List<AiMessage> messages,
            JsonNode responseJsonSchema, List<AiToolDefinition> tools, AiToolChoiceMode toolChoiceMode,
            double temperature, int maxOutputTokens, String bizType, String bizId, String idempotencyKey,
            Duration requestTimeout) {
        this(context, modelProfileCode, messages, responseJsonSchema, tools, toolChoiceMode, temperature,
                maxOutputTokens, bizType, bizId, idempotencyKey, requestTimeout, null);
    }

    public ExecuteGovernedModelTurnCommand(
            SecurityContext context,
            String modelProfileCode,
            List<AiMessage> messages,
            JsonNode responseJsonSchema,
            List<AiToolDefinition> tools,
            AiToolChoiceMode toolChoiceMode,
            double temperature,
            int maxOutputTokens,
            String bizType,
            String bizId,
            String idempotencyKey
    ) {
        this(context, modelProfileCode, messages, responseJsonSchema, tools, toolChoiceMode, temperature,
                maxOutputTokens, bizType, bizId, idempotencyKey, null);
    }

    @Override
    public JsonNode responseJsonSchema() {
        return responseJsonSchema.deepCopy();
    }

    @Override
    public JsonNode ownerSnapshot() {
        return ownerSnapshot == null ? null : ownerSnapshot.deepCopy();
    }

    private static List<AiMessage> immutableMessages(List<AiMessage> messages) {
        Objects.requireNonNull(messages, "messages must not be null");
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("messages must not be empty");
        }
        messages.forEach(message -> Objects.requireNonNull(message, "message must not be null"));
        return List.copyOf(messages);
    }

    private static List<AiToolDefinition> immutableTools(List<AiToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return List.of();
        }
        tools.forEach(tool -> Objects.requireNonNull(tool, "tool must not be null"));
        return List.copyOf(tools);
    }

    private static String requireText(String value, String fieldName) {
        String normalized = normalize(value);
        if (normalized == null) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return normalized;
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
