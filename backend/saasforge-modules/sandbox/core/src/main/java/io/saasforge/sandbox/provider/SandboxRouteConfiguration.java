package io.saasforge.sandbox.provider;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Route metadata cannot supply credentials, security policy or arbitrary transport headers. */
public final class SandboxRouteConfiguration {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private SandboxRouteConfiguration() { }

    public static Map<String, String> parse(String snapshot, Set<String> allowedFields, boolean pinned) {
        try {
            JsonNode root = JSON.readTree(snapshot);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException("routeSnapshot must be a JSON object");
            }
            Map<String, String> fields = new LinkedHashMap<>();
            var iterator = root.properties().iterator();
            while (iterator.hasNext()) {
                var field = iterator.next();
                if (pinned && field.getKey().equals("executionPolicy")) {
                    SandboxExecutionPolicy.fromSnapshot(snapshot);
                    continue;
                }
                if (!allowedFields.contains(field.getKey()) || !field.getValue().isTextual()
                        || field.getValue().asText().isBlank()) {
                    throw new IllegalArgumentException("unsupported sandbox route field: " + field.getKey());
                }
                fields.put(field.getKey(), field.getValue().asText());
            }
            return Map.copyOf(fields);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalArgumentException("routeSnapshot must be a JSON object", exception);
        }
    }
}
