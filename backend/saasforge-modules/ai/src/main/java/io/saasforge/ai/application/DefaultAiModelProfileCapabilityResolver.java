package io.saasforge.ai.application;

import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiResolvedModelProfile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class DefaultAiModelProfileCapabilityResolver implements AiModelProfileCapabilityResolver {

    private final AiModelProfileRegistry registry;
    private final Map<String, AiModelProvider> providersByCode;

    public DefaultAiModelProfileCapabilityResolver(
            AiModelProfileRegistry registry,
            List<AiModelProvider> providers
    ) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        Objects.requireNonNull(providers, "providers must not be null");
        Map<String, AiModelProvider> resolvedProviders = new LinkedHashMap<>();
        for (AiModelProvider provider : providers) {
            AiModelProvider actualProvider = Objects.requireNonNull(provider, "provider must not be null");
            String providerCode = requireText(actualProvider.providerCode(), "providerCode");
            if (resolvedProviders.putIfAbsent(providerCode, actualProvider) != null) {
                throw new IllegalArgumentException("duplicate AI provider: " + providerCode);
            }
        }
        this.providersByCode = Map.copyOf(resolvedProviders);
    }

    @Override
    public AiResolvedModelProfile resolve(Long appId, String modelProfileCode) {
        String profileCode = requireText(modelProfileCode, "modelProfileCode");
        AiModelProfile profile = registry.resolve(appId, profileCode);
        if (profile == null) {
            throw new IllegalArgumentException("AI model profile is not registered: " + profileCode);
        }
        AiModelProvider provider = providersByCode.get(profile.providerCode());
        if (provider == null) {
            throw new IllegalArgumentException("AI provider is not registered: " + profile.providerCode());
        }
        return new AiResolvedModelProfile(profile, provider, provider.capabilities());
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
