package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class JsonAggregation {
    private record Table(String path, String header, String rows, boolean deduplicate) { }

    private final String version;
    private final List<String> refs;
    private final TransformRules.ConflictPolicy conflicts;
    private final TransformRules.ArrayPolicy arrays;
    private final Map<String, Table> tables = new LinkedHashMap<>();
    private final List<FileParseTransformEngine.Trace> traces;
    private final List<FileParseTransformEngine.Problem> problems;

    JsonAggregation(JsonNode rules, List<FileParseTransformEngine.Trace> traces, List<FileParseTransformEngine.Problem> problems) {
        version = TransformRules.version(rules);
        refs = TransformRules.strings(rules, "sourceRefs");
        conflicts = TransformRules.ConflictPolicy.valueOf(rules.has("conflictPolicy") ? TransformRules.text(rules, "conflictPolicy") : "ERROR");
        arrays = TransformRules.ArrayPolicy.valueOf(rules.has("arrayPolicy") ? TransformRules.text(rules, "arrayPolicy") : "DEDUPE");
        this.traces = traces;
        this.problems = problems;
        if (rules.has("tables")) {
            TransformRules.require(rules.path("tables").isArray(), "tables must be an array");
            for (JsonNode definition : rules.path("tables")) {
                String path = TransformRules.pointer(TransformRules.text(definition, "path"));
                String header = TransformRules.pointer(TransformRules.text(definition, "header"));
                String rows = TransformRules.pointer(TransformRules.text(definition, "rows"));
                TransformRules.require(!header.equals(rows), "table header and rows must differ");
                TransformRules.require(!tables.containsKey(path), "duplicate table rule");
                tables.put(path, new Table(path, header, rows, TransformRules.flag(definition, "deduplicate", false)));
            }
        }
    }

    JsonNode aggregate(List<JsonNode> sources) {
        JsonNode value = JsonNodeFactory.instance.objectNode();
        for (int index = 0; index < sources.size(); index++) {
            JsonNode source = sources.get(index);
            TransformRules.require(source != null && source.isObject(), "aggregate sources must be objects of one schema");
            for (Table table : tables.values()) {
                JsonNode candidate = source.at(table.path());
                if (!candidate.isMissingNode() && !validTable(candidate, table)) {
                    problem("TABLE_INVALID", table.path(), "Table requires a non-empty array header and array rows of matching width");
                }
            }
            value = merge(value, source, "", index);
        }
        return value;
    }

    private JsonNode merge(JsonNode current, JsonNode incoming, String path, int sourceIndex) {
        Table table = tables.get(path);
        if (table != null) return table(current, incoming, table, sourceIndex);
        if (current.isObject() && incoming.isObject()) {
            ObjectNode result = (ObjectNode) current.deepCopy();
            // JSONB does not retain object key order; evidence arrays must use a stable traversal.
            incoming.properties().stream().sorted(Map.Entry.comparingByKey()).forEach(field -> {
                String childPath = path + "/" + TransformRules.escape(field.getKey());
                if (result.has(field.getKey())) result.set(field.getKey(), merge(result.get(field.getKey()), field.getValue(), childPath, sourceIndex));
                else {
                    JsonNode admitted = initialize(field.getValue(), childPath);
                    result.set(field.getKey(), admitted);
                    trace(childPath, sourceIndex, field.getValue(), admitted);
                }
            });
            return result;
        }
        if (current.isArray() && incoming.isArray()) {
            JsonNode result = concatenate(current, incoming, arrays == TransformRules.ArrayPolicy.DEDUPE);
            trace(path, sourceIndex, incoming, result);
            return result;
        }
        if (equal(current, incoming)) {
            trace(path, sourceIndex, incoming, current);
            return current.deepCopy();
        }
        if (conflicts == TransformRules.ConflictPolicy.ERROR) {
            problem("AGGREGATION_CONFLICT", path, "Sources disagree; an explicit conflict policy is required");
            trace(path, sourceIndex, incoming, current);
            return current.deepCopy();
        }
        JsonNode result = conflicts == TransformRules.ConflictPolicy.LAST ? incoming.deepCopy() : current.deepCopy();
        trace(path, sourceIndex, incoming, result);
        return result;
    }

    private JsonNode initialize(JsonNode value, String path) {
        Table table = tables.get(path);
        if (table != null && validTable(value, table)) {
            ObjectNode result = (ObjectNode) value.deepCopy();
            TransformRules.set(result, table.rows(), concatenate(JsonNodeFactory.instance.arrayNode(),
                    value.at(table.rows()), table.deduplicate()));
            return result;
        }
        if (value.isArray()) {
            return concatenate(JsonNodeFactory.instance.arrayNode(), value, arrays == TransformRules.ArrayPolicy.DEDUPE);
        }
        if (value.isObject()) {
            ObjectNode result = JsonNodeFactory.instance.objectNode();
            value.properties().stream().sorted(Map.Entry.comparingByKey()).forEach(field -> result.set(field.getKey(),
                    initialize(field.getValue(), path + "/" + TransformRules.escape(field.getKey()))));
            return result;
        }
        return value.deepCopy();
    }

    private JsonNode table(JsonNode current, JsonNode incoming, Table rule, int sourceIndex) {
        if (!validTable(current, rule) || !validTable(incoming, rule)) return current.deepCopy();
        if (!equal(current.at(rule.header()), incoming.at(rule.header()))) {
            problem("TABLE_HEADER_CONFLICT", rule.path(), "Table headers do not match");
            trace(rule.path() + rule.header(), sourceIndex, incoming.at(rule.header()), current.at(rule.header()));
            return current.deepCopy();
        }
        // Merge every other member using normal conflict rules; only the declared rows are continued.
        ObjectNode result = (ObjectNode) current.deepCopy();
        JsonNode rows = concatenate(current.at(rule.rows()), incoming.at(rule.rows()), rule.deduplicate());
        TransformRules.set(result, rule.rows(), rows);
        trace(rule.path() + rule.rows(), sourceIndex, incoming.at(rule.rows()), rows);
        ObjectNode remainder = (ObjectNode) incoming.deepCopy();
        remove(remainder, rule.header());
        remove(remainder, rule.rows());
        remainder.properties().stream().sorted(Map.Entry.comparingByKey()).forEach(field -> {
            String path = rule.path() + "/" + TransformRules.escape(field.getKey());
            if (result.has(field.getKey())) result.set(field.getKey(), merge(result.path(field.getKey()), field.getValue(), path, sourceIndex));
            else {
                JsonNode admitted = initialize(field.getValue(), path);
                result.set(field.getKey(), admitted);
                trace(path, sourceIndex, field.getValue(), admitted);
            }
        });
        return result;
    }

    private static boolean validTable(JsonNode value, Table table) {
        if (!value.isObject()) return false;
        JsonNode header = value.at(table.header());
        JsonNode rows = value.at(table.rows());
        if (!header.isArray() || header.isEmpty() || !rows.isArray()) return false;
        for (JsonNode row : rows) if (!row.isArray() || row.size() != header.size()) return false;
        return true;
    }

    private static void remove(ObjectNode target, String pointer) {
        int separator = pointer.lastIndexOf('/');
        JsonNode parent = separator == 0 ? target : target.at(pointer.substring(0, separator));
        if (parent.isObject()) ((ObjectNode) parent).remove(pointer.substring(separator + 1).replace("~1", "/").replace("~0", "~"));
    }

    static ArrayNode concatenate(JsonNode first, JsonNode second, boolean deduplicate) {
        ArrayNode result = JsonNodeFactory.instance.arrayNode();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode array : List.of(first, second)) {
            for (JsonNode item : array) {
                if (!deduplicate || seen.add(CanonicalJson.toCanonicalString(item))) result.add(item.deepCopy());
            }
        }
        return result;
    }

    static boolean equal(JsonNode first, JsonNode second) {
        return CanonicalJson.toCanonicalString(first).equals(CanonicalJson.toCanonicalString(second));
    }

    private void trace(String path, int sourceIndex, JsonNode before, JsonNode after) {
        traces.add(new FileParseTransformEngine.Trace("/" + sourceIndex + path, path, path, version,
                FileParseTransformEngine.Operation.AGGREGATE, refs, before, after));
    }

    private void problem(String code, String path, String message) {
        problems.add(new FileParseTransformEngine.Problem(code, path, message, true, null));
    }
}
