package io.saasforge.metadatachange.core;

import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

public final class MetadataResourceRegistry {
    private final Map<String, MetadataResourceSchema> schemas;
    private final Map<String, MetadataResourceAccessPolicy> policies;
    private final Map<String, MetadataVersionProvider> providers;
    public MetadataResourceRegistry(Collection<MetadataResourceSchema> schemas,
                                    Collection<MetadataResourceAccessPolicy> policies) {
        this(schemas, policies, java.util.List.of());
    }
    public MetadataResourceRegistry(Collection<MetadataResourceSchema> schemas,
                                    Collection<MetadataResourceAccessPolicy> policies,
                                    Collection<MetadataVersionProvider> providers) {
        this.schemas = index(schemas, MetadataResourceSchema::resourceType);
        this.policies = index(policies, MetadataResourceAccessPolicy::resourceType);
        this.providers = index(providers, MetadataVersionProvider::resourceType);
        if (this.providers.keySet().stream().anyMatch(type -> this.schemas.containsKey(type) || this.policies.containsKey(type))) {
            throw new IllegalArgumentException("Metadata resource cannot have stored and native history sources");
        }
        if (!this.schemas.keySet().equals(this.policies.keySet())) {
            throw new IllegalArgumentException("Each metadata resource requires schema and access policy");
        }
    }
    public MetadataRuntimeSupport runtimeSupport(String type) {
        MetadataVersionProvider provider=providers.get(type);
        return provider==null?schema(type).runtimeSupport():provider.runtimeSupport();
    }
    public java.util.Optional<MetadataVersionProvider> nativeProvider(String type) {
        return java.util.Optional.ofNullable(providers.get(type));
    }
    public void requireStored(String type) {
        if (providers.containsKey(type)) throw new IllegalArgumentException("Cannot append native metadata history: " + type);
        schema(type);
    }
    public MetadataResourceSchema schema(String type) { return required(schemas, type); }
    public MetadataResourceAccessPolicy policy(String type) { return required(policies, type); }
    private static <T> T required(Map<String, T> values, String key) {
        T value = values.get(key);
        if (value == null) throw new IllegalArgumentException("Unregistered metadata resource: " + key);
        return value;
    }
    private static <T> Map<String, T> index(Collection<T> values, Function<T, String> key) {
        Map<String, T> result = new HashMap<>();
        for (T value : values) {
            String type = key.apply(value);
            if (type == null || !type.matches("[A-Z][A-Z0-9_]{0,63}") || result.putIfAbsent(type, value) != null) {
                throw new IllegalArgumentException("Invalid or duplicate metadata resource: " + type);
            }
        }
        return Map.copyOf(result);
    }
}
