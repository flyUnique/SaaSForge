package io.saasforge.ai.core;

import java.util.Set;

public record AiModelProfile(
        String code,
        String providerCode,
        String modelName,
        int maxInputTokens,
        int maxOutputTokens,
        Set<AiInputModality> inputModalities,
        int imageInputTokenReserve,
        int audioInputTokenReserve
) {

    public AiModelProfile(String code, String providerCode, String modelName,
            int maxInputTokens, int maxOutputTokens) {
        this(code, providerCode, modelName, maxInputTokens, maxOutputTokens,
                Set.of(AiInputModality.TEXT), 4096, 8192);
    }

    public AiModelProfile {
        inputModalities = Set.copyOf(inputModalities);
        if (!inputModalities.contains(AiInputModality.TEXT)
                || imageInputTokenReserve < 1 || audioInputTokenReserve < 1) {
            throw new IllegalArgumentException("AI model input policy is invalid");
        }
        code = requireText(code, "code");
        providerCode = requireText(providerCode, "providerCode");
        modelName = requireText(modelName, "modelName");
        if (maxInputTokens < 1) {
            throw new IllegalArgumentException("maxInputTokens must be at least 1");
        }
        if (maxOutputTokens < 1) {
            throw new IllegalArgumentException("maxOutputTokens must be at least 1");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
