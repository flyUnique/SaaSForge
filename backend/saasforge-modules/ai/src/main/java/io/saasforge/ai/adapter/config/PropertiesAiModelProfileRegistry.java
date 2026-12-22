package io.saasforge.ai.adapter.config;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class PropertiesAiModelProfileRegistry implements AiModelProfileRegistry {

    private final AiProperties properties;

    public PropertiesAiModelProfileRegistry(AiProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Override
    public AiModelProfile resolve(Long appId, String code) {
        return findAvailable(appId, code).orElseThrow(() ->
                new IllegalArgumentException("AI model profile is unavailable: " + code.trim()));
    }

    Optional<AiModelProfile> findAvailable(Long appId, String code) {
        io.saasforge.ai.core.AiManagedModelProfile.requireId(appId, "appId");
        String requiredCode = requireText(code, "code");
        AiProperties.ModelProfile profile = properties.getModelProfiles().get(requiredCode);
        return profile == null || profile.isInvalid() ? Optional.empty() : Optional.of(toProfile(requiredCode, profile));
    }

    @Override
    public List<AiModelProfile> listAvailable(Long appId) {
        io.saasforge.ai.core.AiManagedModelProfile.requireId(appId, "appId");
        Map<String, AiProperties.ModelProfile> profiles = properties.getModelProfiles();
        if (profiles.isEmpty()) {
            return List.of();
        }
        String provider = properties.getProvider();
        if (provider == null || provider.isBlank()) {
            return List.of();
        }
        return profiles.entrySet().stream()
                .filter(entry -> entry.getValue() != null && !entry.getValue().isInvalid())
                .map(entry -> toProfile(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(AiModelProfile::code))
                .toList();
    }

    private AiModelProfile toProfile(String code, AiProperties.ModelProfile profile) {
        return new AiModelProfile(
                code,
                requireText(properties.getProvider(), "provider"),
                profile.getModel(),
                profile.getMaxInputTokens(),
                profile.getMaxOutputTokens(),
                profile.getInputModalities(),
                profile.getImageInputTokenReserve(),
                profile.getAudioInputTokenReserve()
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
