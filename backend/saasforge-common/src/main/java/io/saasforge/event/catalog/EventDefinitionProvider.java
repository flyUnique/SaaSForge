package io.saasforge.event.catalog;

import java.util.Collection;

public interface EventDefinitionProvider {

    String sourceModule();

    String providerId();

    Collection<EventDefinition> definitions();
}
