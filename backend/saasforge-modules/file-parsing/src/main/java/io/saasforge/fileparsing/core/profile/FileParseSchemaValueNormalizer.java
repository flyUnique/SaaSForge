package io.saasforge.fileparsing.core.profile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Normalizes only enum fields explicitly opted in by the published business schema. */
public final class FileParseSchemaValueNormalizer {

    public static final String VALUE_ALIASES = "x-file-parse-value-aliases";
    public static final String VALUE_FALLBACK = "x-file-parse-value-fallback";
    public static final String EMPTY_ARRAY_ALIASES = "x-file-parse-empty-array-aliases";

    private FileParseSchemaValueNormalizer() {
    }

    /** Accepts declared spellings at the AI boundary; the persisted output still uses the strict schema. */
    public static JsonNode inputSchema(JsonNode schema) {
        Objects.requireNonNull(schema, "schema must not be null");
        if (!schema.isObject()) {
            return schema.deepCopy();
        }
        ObjectNode result = (ObjectNode) schema.deepCopy();
        if (schema.path("properties").isObject()) {
            ObjectNode properties = result.putObject("properties");
            schema.path("properties").properties().forEach(field ->
                    properties.set(field.getKey(), inputSchema(field.getValue())));
            relaxRequiredFallbackProperties(result, schema);
        }
        if (schema.has("items")) {
            result.set("items", inputSchema(schema.get("items")));
        }
        if (schema.has(EMPTY_ARRAY_ALIASES)) {
            validateEmptyArrayAliases(schema);
            ObjectNode strict = result.deepCopy();
            strict.remove(EMPTY_ARRAY_ALIASES);
            ObjectNode relaxed = JsonNodeFactory.instance.objectNode();
            if (schema.has("description")) {
                relaxed.set("description", schema.get("description").deepCopy());
            }
            ArrayNode alternatives = relaxed.putArray("anyOf");
            alternatives.add(strict);
            alternatives.addObject().put("type", "null");
            alternatives.addObject().put("type", "string")
                    .put("pattern", "^[\\u0000-\\u0020]*(?:"
                            + String.join("|", emptyArrayAliasPatterns(schema))
                            + ")[\\u0000-\\u0020]*$");
            return relaxed;
        }
        if (schema.has(VALUE_ALIASES) || schema.has(VALUE_FALLBACK)) {
            validateValueRules(schema);
            List<String> spellings = new ArrayList<>();
            schema.path("enum").forEach(option -> {
                if (option.isTextual()) {
                    spellings.add(escapeSpelling(option.asText(), true));
                }
            });
            if (schema.has(VALUE_ALIASES)) {
                schema.path(VALUE_ALIASES).propertyNames().iterator()
                        .forEachRemaining(alias -> spellings.add(escapeSpelling(alias, false)));
            }
            result.remove(VALUE_ALIASES);
            result.remove(VALUE_FALLBACK);
            result.remove("enum");
            // Preserve other schema constraints, including any existing allOf/anyOf clauses.
            ArrayNode alternatives = result.withArray("allOf").addObject().putArray("anyOf");
            alternatives.addObject().set("enum", schema.path("enum").deepCopy());
            if (schema.has(VALUE_FALLBACK)) {
                alternatives.addObject().put("type", "string");
                if (acceptsNull(schema.path("type"))) {
                    alternatives.addObject().put("type", "null");
                }
            } else {
                alternatives.addObject().put("type", "string")
                        .put("pattern", "^[\\u0000-\\u0020]*(?:" + String.join("|", spellings)
                                + ")[\\u0000-\\u0020]*$");
            }
        }
        return result;
    }

    public static JsonNode normalize(JsonNode value, JsonNode schema) {
        Objects.requireNonNull(value, "value must not be null");
        Objects.requireNonNull(schema, "schema must not be null");
        if (value.isObject()) {
            ObjectNode result = (ObjectNode) value.deepCopy();
            value.properties().forEach(field -> result.set(field.getKey(),
                    normalize(field.getValue(), schema.path("properties").path(field.getKey()))));
            schema.path("required").forEach(field -> {
                JsonNode propertySchema = schema.path("properties").path(field.asText());
                if (!result.has(field.asText()) && propertySchema.has(VALUE_FALLBACK)) {
                    validateValueRules(propertySchema);
                    result.set(field.asText(), propertySchema.get(VALUE_FALLBACK).deepCopy());
                }
            });
            return result;
        }
        if (value.isArray()) {
            ArrayNode result = (ArrayNode) value.deepCopy();
            for (int index = 0; index < value.size(); index++) {
                result.set(index, normalize(value.get(index), schema.path("items")));
            }
            return result;
        }
        if (schema.has(EMPTY_ARRAY_ALIASES) && isEmptyArrayAlias(value, schema)) {
            return JsonNodeFactory.instance.arrayNode();
        }
        if (!schema.has(VALUE_ALIASES) && !schema.has(VALUE_FALLBACK)) {
            return value.deepCopy();
        }
        validateValueRules(schema);
        JsonNode fallback = schema.get(VALUE_FALLBACK);
        if (value.isNull()) {
            return fallback == null ? value.deepCopy() : fallback.deepCopy();
        }
        if (!value.isTextual()) {
            return value.deepCopy();
        }
        JsonNode aliases = schema.path(VALUE_ALIASES);
        JsonNode allowed = schema.path("enum");
        String text = value.asText().trim();
        JsonNode mapped = aliases.get(text);
        if (mapped != null) {
            return mapped.deepCopy();
        }
        for (JsonNode option : allowed) {
            if (option.isTextual() && option.asText().equalsIgnoreCase(text)) {
                return StringNode.valueOf(option.asText());
            }
        }
        // A fallback is applied only when the published business schema explicitly opts in.
        return fallback == null ? value.deepCopy() : fallback.deepCopy();
    }

    private static void validateEmptyArrayAliases(JsonNode schema) {
        JsonNode aliases = schema.path(EMPTY_ARRAY_ALIASES);
        if (!isArrayType(schema.path("type")) || !aliases.isArray() || aliases.isEmpty()) {
            throw new IllegalArgumentException("empty array aliases require an array schema and a non-empty alias array");
        }
        aliases.forEach(alias -> {
            if (!alias.isTextual() || alias.asText().isBlank()) {
                throw new IllegalArgumentException("empty array aliases must be non-blank strings");
            }
        });
    }

    private static void relaxRequiredFallbackProperties(ObjectNode result, JsonNode schema) {
        if (!schema.path("required").isArray()) {
            return;
        }
        ArrayNode required = JsonNodeFactory.instance.arrayNode();
        schema.path("required").forEach(field -> {
            JsonNode propertySchema = schema.path("properties").path(field.asText());
            if (!propertySchema.has(VALUE_FALLBACK)) {
                required.add(field.deepCopy());
            }
        });
        result.set("required", required);
    }

    private static List<String> emptyArrayAliasPatterns(JsonNode schema) {
        Set<String> spellings = new LinkedHashSet<>();
        spellings.add("");
        schema.path(EMPTY_ARRAY_ALIASES).forEach(alias -> {
            String value = alias.asText();
            spellings.add(escapeSpelling(value, true));
        });
        return List.copyOf(spellings);
    }

    private static boolean isEmptyArrayAlias(JsonNode value, JsonNode schema) {
        validateEmptyArrayAliases(schema);
        if (value == null || value.isNull()) {
            return true;
        }
        if (!value.isTextual()) {
            return false;
        }
        String text = value.asText().trim();
        if (text.isEmpty()) {
            return true;
        }
        for (JsonNode alias : schema.path(EMPTY_ARRAY_ALIASES)) {
            if (alias.asText().trim().equalsIgnoreCase(text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isArrayType(JsonNode type) {
        if (type.isTextual()) {
            return "array".equals(type.asText());
        }
        if (!type.isArray()) {
            return false;
        }
        for (JsonNode item : type) {
            if (item.isTextual() && "array".equals(item.asText())) {
                return true;
            }
        }
        return false;
    }

    private static void validateValueRules(JsonNode schema) {
        JsonNode aliases = schema.path(VALUE_ALIASES);
        JsonNode allowed = schema.path("enum");
        if (!allowed.isArray()) {
            throw new IllegalArgumentException("value normalization rules require an enum");
        }
        if (schema.has(VALUE_ALIASES)) {
            if (!aliases.isObject()) {
                throw new IllegalArgumentException("value aliases require an object mapping and an enum");
            }
            aliases.values().forEach(target -> {
                if (!target.isTextual() || !contains(allowed, target.asText())) {
                    throw new IllegalArgumentException("value alias target must be a declared string enum value");
                }
            });
        }
        if (schema.has(VALUE_FALLBACK)) {
            JsonNode fallback = schema.get(VALUE_FALLBACK);
            if (!fallback.isTextual() || !contains(allowed, fallback.asText())) {
                throw new IllegalArgumentException("value fallback must be a declared string enum value");
            }
        }
    }

    private static boolean acceptsNull(JsonNode type) {
        if (type.isTextual()) {
            return "null".equals(type.asText());
        }
        if (!type.isArray()) {
            return false;
        }
        for (JsonNode option : type) {
            if (option.isTextual() && "null".equals(option.asText())) {
                return true;
            }
        }
        return false;
    }

    private static String escapeSpelling(String value, boolean ignoreAsciiCase) {
        StringBuilder pattern = new StringBuilder();
        for (char character : value.toCharArray()) {
            if (ignoreAsciiCase && ((character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z'))) {
                pattern.append('[').append(Character.toLowerCase(character)).append(Character.toUpperCase(character)).append(']');
            } else {
                if ("\\^$.*+?()[]{}|".indexOf(character) >= 0) {
                    pattern.append('\\');
                }
                pattern.append(character);
            }
        }
        return pattern.toString();
    }

    private static boolean contains(JsonNode allowed, String value) {
        for (JsonNode option : allowed) {
            if (option.isTextual() && option.asText().equals(value)) {
                return true;
            }
        }
        return false;
    }
}
