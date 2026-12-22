package io.saasforge.iam.core.directory;

import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.UserDirectoryGateway;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable server-owned directory coordinates; credentials remain in their adapters. */
public final class ConfiguredDirectorySourceRegistry implements DirectorySourceRegistry {
    private final Map<String, DirectorySourceDefinition> definitions;
    private final Map<DirectorySourceKey, UserDirectoryGateway> gateways;

    public ConfiguredDirectorySourceRegistry(List<DirectorySourceDefinition> sources,
            Map<DirectorySourceKey, UserDirectoryGateway> gateways) {
        var byCode = new HashMap<String, DirectorySourceDefinition>();
        for (var source : sources) {
            if (byCode.putIfAbsent(source.key().sourceCode(), source) != null || !gateways.containsKey(source.key())) {
                throw new IllegalArgumentException("Directory source must have one stable coordinate and adapter");
            }
        }
        definitions = Map.copyOf(byCode);
        this.gateways = Map.copyOf(gateways);
    }

    @Override
    public List<DirectorySourceDefinition> sources() {
        return definitions.values().stream().sorted(java.util.Comparator.comparing(value -> value.key().sourceCode())).toList();
    }

    @Override
    public DirectorySourceDefinition source(String sourceCode) {
        var source = definitions.get(Objects.requireNonNull(sourceCode, "sourceCode"));
        if (source == null) {
            throw new IllegalArgumentException("Directory source is not configured");
        }
        return source;
    }

    @Override
    public UserDirectoryGateway gateway(DirectorySourceKey key) {
        source(key.sourceCode());
        var gateway = gateways.get(key);
        if (gateway == null) {
            throw new IllegalArgumentException("Directory source namespace does not match configuration");
        }
        return gateway;
    }
}
