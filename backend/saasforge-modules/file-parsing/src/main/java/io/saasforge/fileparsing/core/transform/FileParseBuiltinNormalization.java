package io.saasforge.fileparsing.core.transform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.StringNode;

/** The native NORMALIZE algorithm, usable without a production stage context. */
public final class FileParseBuiltinNormalization {
    private FileParseBuiltinNormalization() { }
    public static JsonNode normalize(JsonNode node) {
        if (node == null || node.isNull()) return JsonNodeFactory.instance.nullNode();
        if (node.isObject()) {
            var normalized = JsonNodeFactory.instance.objectNode();
            node.properties().forEach(entry -> normalized.set(entry.getKey(), normalize(entry.getValue())));
            return normalized;
        }
        if (node.isArray()) {
            var normalized = JsonNodeFactory.instance.arrayNode();
            node.forEach(child -> normalized.add(normalize(child)));
            return normalized;
        }
        if (node.isTextual()) return StringNode.valueOf(node.asText().trim());
        return node.deepCopy();
    }
}
