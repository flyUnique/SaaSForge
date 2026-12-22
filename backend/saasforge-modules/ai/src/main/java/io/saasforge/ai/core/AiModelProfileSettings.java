package io.saasforge.ai.core;

import java.util.Set;

/** Deployment-neutral model configuration. Gateway identity and credentials are never stored here. */
public record AiModelProfileSettings(String modelName, int maxInputTokens, int maxOutputTokens,
        Set<AiInputModality> inputModalities, int imageInputTokenReserve, int audioInputTokenReserve) {
    public AiModelProfileSettings {
        var validated = new AiModelProfile("validation", "validation", modelName, maxInputTokens,
                maxOutputTokens, inputModalities, imageInputTokenReserve, audioInputTokenReserve);
        modelName = validated.modelName();
        inputModalities = validated.inputModalities();
        if (modelName.length() > 255) throw new IllegalArgumentException("modelName is too long");
    }
    public AiModelProfile toProfile(String code, String providerCode) {
        return new AiModelProfile(code, providerCode, modelName, maxInputTokens, maxOutputTokens,
                inputModalities, imageInputTokenReserve, audioInputTokenReserve);
    }
}
