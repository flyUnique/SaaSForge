package io.saasforge.externalautomation.application;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class InMemoryExternalOperationRegistry implements ExternalOperationRegistry {

    private final Map<String, ExternalOperationDefinition> definitions;

    public InMemoryExternalOperationRegistry() {
        this(List.of());
    }

    public InMemoryExternalOperationRegistry(List<ExternalOperationDefinition> definitions) {
        this.definitions = definitions.stream().collect(Collectors.toUnmodifiableMap(
                InMemoryExternalOperationRegistry::key,
                Function.identity()
        ));
    }

    @Override
    public Optional<ExternalOperationDefinition> find(String siteCode, String operationCode, String operationVersion) {
        return Optional.ofNullable(definitions.get(siteCode + ":" + operationCode + ":" + operationVersion));
    }

    private static String key(ExternalOperationDefinition definition) {
        return definition.siteCode() + ":" + definition.operationCode() + ":" + definition.operationVersion();
    }
}
