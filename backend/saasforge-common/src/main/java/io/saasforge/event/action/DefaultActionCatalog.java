package io.saasforge.event.action;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class DefaultActionCatalog implements ActionCatalog {

    private static final Comparator<ActionDefinition> NOTIFICATION_ORDER = Comparator
            .comparing(ActionDefinition::sourceModule)
            .thenComparing(ActionDefinition::actionCode)
            .thenComparing(ActionDefinition::outcome)
            .thenComparingInt(ActionDefinition::schemaVersion);

    private final Map<ActionKey, RegisteredDefinition> definitions;
    private final List<ActionDefinition> notificationDefinitions;

    public DefaultActionCatalog(List<ActionDefinitionProvider> providers) {
        Map<ActionKey, RegisteredDefinition> registeredDefinitions = new HashMap<>();
        for (ActionDefinitionProvider provider : Objects.requireNonNull(providers, "providers must not be null")) {
            String providerSourceModule = requireProviderText(provider.sourceModule(), "sourceModule");
            String providerId = requireProviderText(provider.providerId(), "providerId");
            Collection<ActionDefinition> providerDefinitions = provider.definitions();
            if (providerDefinitions == null) {
                throw new IllegalStateException(
                        "action definition provider definitions must not be null: providerId=" + providerId
                );
            }
            if (providerDefinitions.isEmpty()) {
                throw new IllegalStateException(
                        "action definition provider definitions must not be empty: providerId=" + providerId
                );
            }
            for (ActionDefinition definition : providerDefinitions) {
                if (definition == null) {
                    throw new IllegalStateException(
                            "action definition provider definitions must not contain null: providerId=" + providerId
                    );
                }
                if (!providerSourceModule.equals(definition.sourceModule())) {
                    throw new IllegalStateException(
                            "action definition sourceModule mismatch: providerId=" + providerId
                                    + ", providerSourceModule=" + providerSourceModule
                                    + ", definitionSourceModule=" + definition.sourceModule()
                    );
                }
                ActionKey key = new ActionKey(
                        definition.actionCode(),
                        definition.outcome(),
                        definition.schemaVersion()
                );
                RegisteredDefinition registeredDefinition = new RegisteredDefinition(
                        providerId,
                        definition
                );
                RegisteredDefinition existing = registeredDefinitions.putIfAbsent(key, registeredDefinition);
                if (existing != null) {
                    throw new IllegalStateException(
                            "duplicate action definition: actionCode=" + definition.actionCode()
                                    + ", outcome=" + definition.outcome()
                                    + ", schemaVersion=" + definition.schemaVersion()
                                    + ", existingProviderId=" + existing.providerId()
                                    + ", conflictingProviderId=" + providerId
                    );
                }
            }
        }
        definitions = Map.copyOf(registeredDefinitions);
        notificationDefinitions = definitions.values().stream()
                .map(RegisteredDefinition::definition)
                .filter(ActionDefinition::notificationTriggerable)
                .sorted(NOTIFICATION_ORDER)
                .toList();
    }

    @Override
    public Optional<ActionDefinition> find(String actionCode, ActionOutcome outcome, int schemaVersion) {
        return Optional.ofNullable(definitions.get(new ActionKey(actionCode, outcome, schemaVersion)))
                .map(RegisteredDefinition::definition);
    }

    @Override
    public List<ActionDefinition> notificationDefinitions() {
        return notificationDefinitions;
    }

    private static String requireProviderText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "action definition provider " + fieldName + " must not be blank"
            );
        }
        return value;
    }

    private record ActionKey(String actionCode, ActionOutcome outcome, int schemaVersion) {
    }

    private record RegisteredDefinition(String providerId, ActionDefinition definition) {
    }
}
