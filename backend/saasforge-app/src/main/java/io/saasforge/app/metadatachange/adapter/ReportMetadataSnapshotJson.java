package io.saasforge.app.metadatachange.adapter;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;

/** External display projection only; does not alter native canonical serialization or native digests. */
final class ReportMetadataSnapshotJson {
    private ReportMetadataSnapshotJson() { }

    static String write(ReportCanonicalJson json, ReportDefinitionPayload payload) {
        // Work on the typed tree, before parsing would erase the distinction between int and Long.
        return json.write(stringifyLongs(json.tree(payload)));
    }

    private static JsonNode stringifyLongs(JsonNode value) {
        if (value.isLong()) return JsonNodeFactory.instance.textNode(value.asText());
        if (value.isObject()) {
            var result = JsonNodeFactory.instance.objectNode();
            value.properties().forEach(entry -> result.set(entry.getKey(), stringifyLongs(entry.getValue())));
            return result;
        }
        if (value.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            value.forEach(item -> result.add(stringifyLongs(item)));
            return result;
        }
        return value;
    }
}
