package io.saasforge.event.catalog;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class DefaultEventCatalog implements EventCatalog {

    private static final Comparator<EventDefinition> NOTIFICATION_ORDER = Comparator
            .comparing(EventDefinition::sourceModule)
            .thenComparing(EventDefinition::eventType);

    private final Map<EventKey, RegisteredDefinition> definitions;
    private final List<EventDefinition> notificationDefinitions;

    public DefaultEventCatalog(List<EventDefinitionProvider> providers) {
        Map<EventKey, RegisteredDefinition> registeredDefinitions = new HashMap<>();
        for (EventDefinitionProvider provider : providers) {
            for (EventDefinition definition : provider.definitions()) {
                if (!provider.sourceModule().equals(definition.sourceModule())) {
                    throw new IllegalStateException(
                            "event definition sourceModule mismatch: providerId=" + provider.providerId()
                                    + ", providerSourceModule=" + provider.sourceModule()
                                    + ", definitionSourceModule=" + definition.sourceModule()
                    );
                }
                EventKey key = new EventKey(definition.eventType(), definition.schemaVersion());
                RegisteredDefinition registeredDefinition = new RegisteredDefinition(provider.providerId(), definition);
                RegisteredDefinition existing = registeredDefinitions.putIfAbsent(key, registeredDefinition);
                if (existing != null) {
                    throw new IllegalStateException(
                            "duplicate event definition: eventType=" + definition.eventType()
                                    + ", schemaVersion=" + definition.schemaVersion()
                                    + ", existingProviderId=" + existing.providerId()
                                    + ", conflictingProviderId=" + provider.providerId()
                    );
                }
            }
        }
        definitions = Map.copyOf(registeredDefinitions);
        notificationDefinitions = definitions.values().stream()
                .map(RegisteredDefinition::definition)
                .filter(EventDefinition::notificationTriggerable)
                .sorted(NOTIFICATION_ORDER)
                .toList();
    }

    @Override
    public Optional<EventDefinition> find(String eventType, int schemaVersion) {
        return Optional.ofNullable(definitions.get(new EventKey(eventType, schemaVersion)))
                .map(RegisteredDefinition::definition);
    }

    @Override
    public List<EventDefinition> notificationDefinitions() {
        return notificationDefinitions;
    }

    private record EventKey(String eventType, int schemaVersion) {
    }

    private record RegisteredDefinition(String providerId, EventDefinition definition) {
    }
}
