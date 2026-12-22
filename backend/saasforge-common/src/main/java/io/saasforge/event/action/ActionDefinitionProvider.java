package io.saasforge.event.action;

import java.util.Collection;

public interface ActionDefinitionProvider {

    String sourceModule();

    String providerId();

    Collection<ActionDefinition> definitions();
}
