package io.saasforge.ai.port;

import java.util.Map;
import java.util.Objects;

/** Provider-owned native metadata; configuration is one-way fingerprinted and dependency classes are hashed by the host. */
public record AiNativeProviderBinding(String schemaVersion, String providerCode, String configurationDigest,
        Map<String, Class<?>> implementationDependencies) {
    public static final String VERSION = "ai-provider-native-binding/v1";
    public AiNativeProviderBinding {
        if (!VERSION.equals(schemaVersion) || providerCode == null || !providerCode.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
                || configurationDigest == null || !configurationDigest.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("invalid native AI provider binding");
        implementationDependencies = Map.copyOf(Objects.requireNonNull(implementationDependencies));
        if (implementationDependencies.isEmpty() || implementationDependencies.size() > 32
                || implementationDependencies.keySet().stream().anyMatch(key -> !key.matches("[a-z][a-z0-9._-]{0,63}")))
            throw new IllegalArgumentException("native AI implementation closure required");
    }
}
