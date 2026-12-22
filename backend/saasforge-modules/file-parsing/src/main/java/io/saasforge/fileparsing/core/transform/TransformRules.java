package io.saasforge.fileparsing.core.transform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class TransformRules {
    enum ValueType { COPY, STRING, DECIMAL, INTEGER, DATE, ENUM, ARRAY }
    enum ConflictPolicy { ERROR, FIRST, LAST }
    enum ArrayPolicy { DEDUPE, APPEND }

    record Field(String id, String source, String target, ValueType type, JsonNode definition, List<Field> items) { }

    private TransformRules() { }

    static String version(JsonNode rules) {
        require(rules != null && rules.isObject(), "rules must be an object");
        return text(rules, "version");
    }

    static String text(JsonNode node, String name) {
        JsonNode value = node.path(name);
        require(value.isTextual() && !value.asText().isBlank(), name + " must be a non-blank string");
        return value.asText();
    }

    static boolean flag(JsonNode node, String name, boolean fallback) {
        if (!node.has(name)) return fallback;
        require(node.path(name).isBoolean(), name + " must be boolean");
        return node.path(name).booleanValue();
    }

    static List<String> strings(JsonNode node, String name) {
        if (!node.has(name)) return List.of();
        require(node.path(name).isArray(), name + " must be an array of strings");
        List<String> result = new ArrayList<>();
        for (JsonNode item : node.path(name)) {
            require(item.isTextual(), name + " must contain strings");
            result.add(item.asText());
        }
        return List.copyOf(result);
    }

    static List<Field> fields(JsonNode rules) {
        require(rules.path("fields").isArray(), "fields must be an array");
        List<Field> result = new ArrayList<>();
        for (JsonNode rule : rules.path("fields")) {
            require(rule.isObject(), "field rule must be an object");
            require(rule.path("source").isTextual(), "source must be a JSON Pointer string");
            String source = pointer(rule.path("source").asText());
            String target = pointer(text(rule, "target"));
            require(!target.isEmpty(), "target must point to an object member");
            for (Field previous : result) {
                require(!overlaps(previous.target(), target), "mapping targets must not overlap");
            }
            ValueType type = ValueType.valueOf(text(rule, "type").toUpperCase(java.util.Locale.ROOT));
            flag(rule, "required", false);
            if (flag(rule, "repairOnInvalid", false)) {
                require(java.util.Set.of(ValueType.DECIMAL, ValueType.INTEGER, ValueType.DATE, ValueType.ENUM).contains(type),
                        "repairOnInvalid requires a scalar typed conversion");
                require((rule.has("id") ? text(rule, "id") : target).length() <= 256, "repair rule id exceeds budget");
            }
            List<Field> items = type == ValueType.ARRAY ? fields(rule.path("items")) : List.of();
            if (type == ValueType.DATE) java.time.format.DateTimeFormatter.ofPattern(text(rule, "pattern"));
            if (rule.has("factor")) {
                require(type == ValueType.DECIMAL || type == ValueType.INTEGER, "factor requires a numeric type");
            }
            if (type == ValueType.ENUM) {
                require(rule.path("enum").isArray() && !rule.path("enum").isEmpty(), "enum requires non-empty values");
                strings(rule, "enum");
                if (rule.has("aliases")) require(rule.path("aliases").isObject(), "aliases must be an object");
                io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer.inputSchema(enumSchema(rule));
            }
            result.add(new Field(rule.has("id") ? text(rule, "id") : target, source, target, type, rule.deepCopy(), items));
        }
        return List.copyOf(result);
    }

    static ObjectNode enumSchema(JsonNode rule) {
        ObjectNode schema = JsonNodeFactory.instance.objectNode();
        schema.put("type", "string");
        schema.set("enum", rule.path("enum").deepCopy());
        schema.set(io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer.VALUE_ALIASES,
                rule.has("aliases") ? rule.path("aliases").deepCopy() : JsonNodeFactory.instance.objectNode());
        return schema;
    }

    static String textOrNumber(JsonNode value) {
        require(value.isTextual() || value.isNumber(), "value must be text or a number");
        return value.isTextual() ? value.asText() : value.toString();
    }

    static String pointer(String value) {
        require(value.isEmpty() || value.startsWith("/"), "JSON Pointer must be empty or start with /");
        require(!value.matches(".*~(?![01]).*"), "invalid JSON Pointer escape");
        return value;
    }

    static String escape(String name) { return name.replace("~", "~0").replace("/", "~1"); }

    public static void set(ObjectNode root, String pointer, JsonNode value) {
        String[] parts = pointer.substring(1).split("/", -1);
        ObjectNode current = root;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].replace("~1", "/").replace("~0", "~");
            if (i == parts.length - 1) current.set(part, value.deepCopy());
            else {
                if (!current.has(part)) current.putObject(part);
                require(current.path(part).isObject(), "target parent must be an object");
                current = (ObjectNode) current.path(part);
            }
        }
    }

    private static boolean overlaps(String first, String second) {
        return first.equals(second) || first.startsWith(second + "/") || second.startsWith(first + "/");
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(Objects.requireNonNull(message));
    }
}
