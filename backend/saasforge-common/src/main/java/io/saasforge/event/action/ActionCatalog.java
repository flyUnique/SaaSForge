package io.saasforge.event.action;

import java.util.List;
import java.util.Optional;

public interface ActionCatalog {

    Optional<ActionDefinition> find(String actionCode, ActionOutcome outcome, int schemaVersion);

    List<ActionDefinition> notificationDefinitions();
}
