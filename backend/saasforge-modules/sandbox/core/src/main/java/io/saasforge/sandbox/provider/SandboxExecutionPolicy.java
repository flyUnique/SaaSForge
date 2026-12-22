package io.saasforge.sandbox.provider;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Trusted profile policy, persisted with the instance and reused for every retry. */
public record SandboxExecutionPolicy(boolean networkAllowed, boolean backgroundProcessAllowed) {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    public static SandboxExecutionPolicy restricted() {
        return new SandboxExecutionPolicy(false, false);
    }

    public String pinTo(String routeSnapshot) {
        ObjectNode route = object(routeSnapshot);
        route.putObject("executionPolicy")
                .put("networkAllowed", networkAllowed)
                .put("backgroundProcessAllowed", backgroundProcessAllowed);
        return route.toString();
    }

    public static SandboxExecutionPolicy fromSnapshot(String routeSnapshot) {
        JsonNode policy = object(routeSnapshot).get("executionPolicy");
        if (policy == null) {
            return restricted();
        }
        if (!policy.isObject() || !policy.path("networkAllowed").isBoolean()
                || !policy.path("backgroundProcessAllowed").isBoolean()) {
            throw new IllegalArgumentException("invalid pinned sandbox execution policy");
        }
        return new SandboxExecutionPolicy(policy.get("networkAllowed").booleanValue(),
                policy.get("backgroundProcessAllowed").booleanValue());
    }

    private static ObjectNode object(String value) {
        try {
            JsonNode node = JSON.readTree(value);
            if (node instanceof ObjectNode object) {
                return object;
            }
        } catch (Exception exception) {
            throw new IllegalArgumentException("sandbox route snapshot must be a JSON object", exception);
        }
        throw new IllegalArgumentException("sandbox route snapshot must be a JSON object");
    }
}
