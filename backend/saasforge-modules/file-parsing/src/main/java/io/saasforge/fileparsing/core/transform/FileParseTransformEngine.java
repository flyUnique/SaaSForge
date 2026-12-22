package io.saasforge.fileparsing.core.transform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pure, deterministic transforms. Inputs are never mutated; result JSON and trace JSON are defensively copied.
 * Rules are server-owned versioned configuration, never candidate identity or authorization evidence.
 * Every rule object requires a non-blank string {@code version}; optional {@code sourceRefs} is an array of
 * opaque evidence references, kept exclusively in traces. Rule errors produce blocking {@code RULE_INVALID};
 * invalid field values produce blocking problems and are omitted from the mapped value (never silently defaulted).
 *
 * <p>Clean example: {@code {"version":"v1","trim":true,"nullAliases":["n/a"],"deduplicateArrays":true}}.
 * Flags default false. Aliases match text exactly after optional trim. Cleaning recurses through objects/arrays;
 * deduplication retains first occurrence and compares canonical JSON (object order and numeric scale ignored).
 *
 * <p>Map example: {@code {"version":"v1","fields":[{"id":"size","source":"/raw/size",
 * "target":"/size","type":"decimal","factor":"0.01"}]}}. Sources are RFC 6901 JSON Pointers;
 * targets are non-root object-member pointers (intermediate objects are created; array indices are not inferred).
 * Supported types: {@code copy,string,decimal,integer,date,enum,array}. Strings require text; numbers accept
 * strict JSON numeric text or numeric nodes, use BigDecimal and optional decimal {@code factor}; integers
 * require an exact integral result. Dates require explicit Java {@code pattern} (use {@code uuuu/MM/dd}),
 * strict calendar validity, and emit ISO dates. Enums require string {@code enum} values and optional
 * {@code aliases} object, reusing schema normalization. A missing source may use an explicit {@code default};
 * a present invalid/null value never triggers defaults. Missing {@code required:true} sources block.
 * Array example: {@code {"source":"/rows","target":"/items","type":"array","items":{"fields":[
 * {"source":"/n","target":"/number","type":"integer"}]}}. Item source pointers are relative to each
 * element; traces carry concrete absolute indices. Mapping targets must not overlap. Unmapped properties are omitted.
 *
 * <p>Aggregate example: {@code {"version":"v1","conflictPolicy":"ERROR","arrayPolicy":"DEDUPE",
 * "tables":[{"path":"/table","header":"/columns","rows":"/rows","deduplicate":true}]}}.
 * Sources must be objects of one already verified schema/group, in page order; caller owns schema/group admission.
 * Object fields are traversed in key order for durable evidence; source and array order remain unchanged.
 * Arrays default to canonical first-occurrence deduplication; APPEND is explicit.
 * Conflicting values block by default; FIRST or LAST explicitly selects a winner. Tables require identical nonempty
 * array headers and array rows of matching width; header conflicts always block. Table row deduplication defaults
 * false. Header/rows are pointers relative to the table. Empty source lists produce an empty object.
 * Aggregate trace source pointers begin with the zero-based source index. All traces stay outside the candidate JSON.
 */
public final class FileParseTransformEngine {
    public FileParseTransformEngine(ObjectMapper mapper) {
        Objects.requireNonNull(mapper, "mapper");
    }

    public Result clean(JsonNode source, JsonNode rules) {
        Objects.requireNonNull(source, "source");
        List<Trace> traces = new ArrayList<>();
        try {
            String version = TransformRules.version(rules);
            boolean trim = TransformRules.flag(rules, "trim", false);
            boolean deduplicate = TransformRules.flag(rules, "deduplicateArrays", false);
            List<String> aliases = TransformRules.strings(rules, "nullAliases");
            List<String> refs = TransformRules.strings(rules, "sourceRefs");
            return new Result(cleanValue(source, "", "", version, trim, deduplicate, aliases, refs, traces), traces, List.of());
        } catch (IllegalArgumentException exception) {
            return invalid(source);
        }
    }

    public Result map(JsonNode source, JsonNode rules) {
        Objects.requireNonNull(source, "source");
        List<Trace> traces = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        try {
            String version = TransformRules.version(rules);
            var fields = TransformRules.fields(rules);
            JsonNode value = new PointerMapping(version, TransformRules.strings(rules, "sourceRefs"), traces, problems)
                    .map(source, fields, "", "");
            return new Result(value, traces, problems);
        } catch (IllegalArgumentException exception) {
            return invalid(JsonNodeFactory.instance.objectNode());
        }
    }

    public Result aggregate(List<JsonNode> sources, JsonNode rules) {
        Objects.requireNonNull(sources, "sources");
        List<Trace> traces = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        try {
            JsonNode value = new JsonAggregation(rules, traces, problems).aggregate(sources);
            return new Result(value, traces, problems);
        } catch (IllegalArgumentException exception) {
            return invalid(JsonNodeFactory.instance.objectNode());
        }
    }

    private JsonNode cleanValue(JsonNode source, String sourcePath, String targetPath, String version, boolean trim, boolean deduplicate,
                                List<String> aliases, List<String> refs, List<Trace> traces) {
        if (source.isObject()) {
            ObjectNode target = JsonNodeFactory.instance.objectNode();
            // JSON object order is not durable in JSONB; trace arrays must replay in the same order.
            source.properties().stream().sorted(java.util.Map.Entry.comparingByKey()).forEach(field -> target.set(field.getKey(), cleanValue(field.getValue(),
                    sourcePath + "/" + TransformRules.escape(field.getKey()), targetPath + "/" + TransformRules.escape(field.getKey()),
                    version, trim, deduplicate, aliases, refs, traces)));
            return target;
        }
        if (source.isArray()) {
            ArrayNode cleaned = JsonNodeFactory.instance.arrayNode();
            ArrayNode result = JsonNodeFactory.instance.arrayNode();
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            for (int index = 0; index < source.size(); index++) {
                List<Trace> itemTraces = new ArrayList<>();
                JsonNode item = cleanValue(source.get(index), sourcePath + "/" + index,
                        targetPath + "/" + result.size(), version, trim, deduplicate, aliases, refs, itemTraces);
                cleaned.add(item.deepCopy());
                if (!deduplicate || seen.add(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(item))) {
                    result.add(item);
                    traces.addAll(itemTraces);
                }
            }
            if (result.size() != cleaned.size()) traces.add(new Trace(sourcePath, targetPath, "clean", version,
                    Operation.DEDUPLICATE, refs, source, result));
            return result;
        }
        if (!source.isTextual()) return source.deepCopy();
        String text = trim ? source.asText().trim() : source.asText();
        JsonNode target = aliases.contains(text) ? JsonNodeFactory.instance.nullNode() : JsonNodeFactory.instance.stringNode(text);
        if (!target.equals(source)) traces.add(new Trace(sourcePath, targetPath, "clean", version,
                target.isNull() ? Operation.NULL_ALIAS : Operation.TRIM, refs, source, target));
        return target;
    }

    private static Result invalid(JsonNode value) {
        return new Result(value, List.of(), List.of(new Problem("RULE_INVALID", "", "Transform rules or source shape are invalid", true, null)));
    }

    public enum Operation { TRIM, NULL_ALIAS, DEDUPLICATE, MAP, DEFAULT, AGGREGATE, COLLECT, REPLACE }

    public record Trace(String sourcePointer, String targetPointer, String ruleId, String ruleVersion,
                        Operation operation, List<String> sourceRefs, JsonNode before, JsonNode after) {
        public Trace {
            Objects.requireNonNull(sourcePointer, "sourcePointer");
            Objects.requireNonNull(targetPointer, "targetPointer");
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(ruleVersion, "ruleVersion");
            Objects.requireNonNull(operation, "operation");
            sourceRefs = List.copyOf(sourceRefs);
            before = Objects.requireNonNull(before, "before").deepCopy();
            after = Objects.requireNonNull(after, "after").deepCopy();
        }
        @Override public JsonNode before() { return before.deepCopy(); }
        @Override public JsonNode after() { return after.deepCopy(); }
    }

    public record DeferredConversion(String sourcePointer, JsonNode value, String ruleId) {
        public DeferredConversion {
            Objects.requireNonNull(sourcePointer, "sourcePointer");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(ruleId, "ruleId");
            if (value.isObject() || value.isArray() || value.isMissingNode() || ruleId.isBlank() || ruleId.length() > 256) {
                throw new IllegalArgumentException("deferred conversion requires bounded scalar evidence");
            }
            value = value.deepCopy();
        }
        @Override public JsonNode value() { return value.deepCopy(); }
    }

    public record Problem(String code, String path, String message, boolean blocking, DeferredConversion repair) {
        public Problem {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(message, "message");
            if (repair != null && (blocking || !"MAPPING_REPAIR_REQUIRED".equals(code))) {
                throw new IllegalArgumentException("repair evidence must identify a pending quality conversion");
            }
        }
    }

    public record Result(JsonNode value, List<Trace> transformations, List<Problem> problems) {
        public Result {
            value = Objects.requireNonNull(value, "value").deepCopy();
            transformations = List.copyOf(transformations);
            problems = List.copyOf(problems);
        }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
}
