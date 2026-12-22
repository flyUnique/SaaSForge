package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.port.FunctionDefinitionProvider;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class FunctionDefinitionRegistry {

    private final Map<String, FunctionDefinition> definitions;

    public FunctionDefinitionRegistry(List<FunctionDefinitionProvider> providers) {
        Objects.requireNonNull(providers, "providers must not be null");
        Map<String, FunctionDefinition> collected = new HashMap<>();
        for (FunctionDefinitionProvider provider : providers) {
            if (provider == null) {
                throw new IllegalArgumentException("function definition provider must not be null");
            }
            List<FunctionDefinition> provided = provider.definitions();
            if (provided == null) {
                throw new IllegalArgumentException("function definitions must not be null");
            }
            for (FunctionDefinition definition : provided) {
                if (definition == null) {
                    throw new IllegalArgumentException("function definition must not be null");
                }
                FunctionDefinition previous = collected.put(definition.functionCode(), definition);
                if (previous != null) {
                    throw new IllegalStateException(
                            "duplicate managed function code: " + definition.functionCode());
                }
            }
        }
        this.definitions = Map.copyOf(collected);
    }

    public Optional<FunctionDefinition> find(String functionCode) {
        if (functionCode == null || functionCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(definitions.get(functionCode));
    }

    public Map<String, FunctionDefinition> all() {
        return definitions;
    }
}
