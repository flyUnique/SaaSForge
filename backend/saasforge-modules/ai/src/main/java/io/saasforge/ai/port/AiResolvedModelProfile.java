package io.saasforge.ai.port;

import io.saasforge.ai.core.AiModelProfile;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record AiResolvedModelProfile(
        AiModelProfile profile,
        AiModelProvider provider,
        Set<AiProviderCapability> supportedCapabilities
) {

    public AiResolvedModelProfile {
        profile = Objects.requireNonNull(profile, "profile must not be null");
        provider = Objects.requireNonNull(provider, "provider must not be null");
        if (!profile.providerCode().equals(provider.providerCode())) {
            throw new IllegalArgumentException("profile providerCode must match resolved provider");
        }
        supportedCapabilities = immutableCapabilities(supportedCapabilities);
    }

    private static Set<AiProviderCapability> immutableCapabilities(Set<AiProviderCapability> capabilities) {
        Objects.requireNonNull(capabilities, "supportedCapabilities must not be null");
        LinkedHashSet<AiProviderCapability> copy = new LinkedHashSet<>();
        capabilities.forEach(capability -> copy.add(Objects.requireNonNull(capability, "capability must not be null")));
        return Collections.unmodifiableSet(copy);
    }
}
