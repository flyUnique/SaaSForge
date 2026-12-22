package io.saasforge.agent.core.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Objects;

/**
 * Removes platform schema extensions (including credential and route configuration), recursively.
 */
public final class AgentModelVisibleSchema {
    private AgentModelVisibleSchema() {}

    public static JsonNode sanitize(JsonNode schema) {
        JsonNode visible = Objects.requireNonNull(schema).deepCopy();
        strip(visible);
        return visible;
    }

    private static void strip(JsonNode node) {
        if (node.isObject()) {
            var internal = new ArrayList<String>();
            node.propertyNames().iterator()
                    .forEachRemaining(
                            name -> {
                                if (name.startsWith("x-saasforge-")) internal.add(name);
                            });
            ((ObjectNode) node).remove(internal);
        }
        if (node.isObject() || node.isArray())
            node.forEach(AgentModelVisibleSchema::strip);
    }
}
