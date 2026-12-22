package io.saasforge.app.metadatarelease.web;

import tools.jackson.databind.JsonNode;
import java.util.Iterator;
import java.util.Set;

/** Strict shared wire parsing for metadata release management. */
final class MetadataReleaseJsonInput {
    private MetadataReleaseJsonInput() { }
    static JsonNode requiredArray(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray()) {
            throw invalid();
        }
        return value;
    }

    static void object(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) {
            throw invalid();
        }
        Iterator<String> fields = node.propertyNames().iterator();
        while (fields.hasNext()) {
            if (!allowed.contains(fields.next())) {
                throw invalid();
            }
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.textValue().isBlank()
                || !value.textValue().equals(value.textValue().trim())) {
            throw invalid();
        }
        return value.textValue();
    }

    static Long positiveTextLong(JsonNode node, String field) {
        try {
            return io.saasforge.common.json.LongValueContract.positiveString(text(node, field), field);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("METADATA_RELEASE_REQUEST_INVALID"); }
}
