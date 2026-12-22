package io.saasforge.event.catalog;

import java.util.List;
import java.util.Optional;

public interface EventCatalog {

    Optional<EventDefinition> find(String eventType, int schemaVersion);

    List<EventDefinition> notificationDefinitions();
}
