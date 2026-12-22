package io.saasforge.agent.adapter.agentscope;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;

/** Provider object envelope; the accepted value still follows the unmodified platform schema. */
public final class AgentScopeStructuredOutput {
    private static final ObjectMapper JSON =
            tools.jackson.databind.json.JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    private AgentScopeStructuredOutput() {}

    public static JsonNode schema(JsonNode frozen) {
        var content = frozen.deepCopy();
        rebaseLocalReferences(content);
        var envelope =
                JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        envelope.putObject("properties").set("output", content);
        envelope.putArray("required").add("output");
        return envelope;
    }

    private static void rebaseLocalReferences(JsonNode node) {
        // A nested $id starts its own schema resource; its fragments remain relative to that
        // resource.
        if (node.isObject() && node.path("$id").isTextual()) return;
        if (node instanceof ObjectNode object) {
            for (String keyword : java.util.List.of("$ref", "$dynamicRef")) {
                var value = object.get(keyword);
                if (value != null && value.isTextual()) {
                    String ref = value.asText();
                    if (ref.equals("#") || ref.startsWith("#/"))
                        object.put(keyword, "#/properties/output" + ref.substring(1));
                }
            }
        }
        // Traverse schema-bearing keywords only; default/const/enum/examples are instance data.
        for (String keyword :
                java.util.List.of(
                        "properties",
                        "patternProperties",
                        "$defs",
                        "definitions",
                        "dependentSchemas",
                        "dependencies")) {
            var mapping = node.path(keyword);
            if (mapping.isObject())
                mapping.forEach(
                        value -> {
                            if (value.isObject()) rebaseLocalReferences(value);
                        });
        }
        for (String keyword :
                java.util.List.of(
                        "items",
                        "additionalItems",
                        "additionalProperties",
                        "contains",
                        "propertyNames",
                        "not",
                        "if",
                        "then",
                        "else",
                        "unevaluatedProperties",
                        "unevaluatedItems",
                        "contentSchema")) {
            var child = node.path(keyword);
            if (child.isObject()) rebaseLocalReferences(child);
            else if (child.isArray())
                child.forEach(AgentScopeStructuredOutput::rebaseLocalReferences);
        }
        for (String keyword : java.util.List.of("allOf", "anyOf", "oneOf", "prefixItems")) {
            var children = node.path(keyword);
            if (children.isArray())
                children.forEach(AgentScopeStructuredOutput::rebaseLocalReferences);
        }
    }

    public static JsonNode decode(String text) {
        try {
            var envelope = JSON.readTree(text);
            if (envelope == null
                    || !envelope.isObject()
                    || envelope.size() != 1
                    || !envelope.has("output")) throw invalid();
            return envelope.get("output").deepCopy();
        } catch (Exception failure) {
            throw invalid();
        }
    }

    public static String display(String text) {
        var value = decode(text);
        return value.isTextual() ? value.asText() : value.toString();
    }

    private static AgentRuntimePolicyException invalid() {
        return new AgentRuntimePolicyException("AGENT_FINAL_SCHEMA_INVALID");
    }
}
