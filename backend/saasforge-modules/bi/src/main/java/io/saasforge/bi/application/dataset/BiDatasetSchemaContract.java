package io.saasforge.bi.application.dataset;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BiDatasetSchemaContract {

    private static final int MAX_SCHEMA_BYTES = 65_536;
    private static final int MAX_DEPTH = 8;
    private static final int MAX_PARAMETERS = 64;
    private static final int MAX_COLUMNS = 64;
    private static final int MAX_NAME_LENGTH = 128;
    private static final Set<String> PARAMETER_ROOT_FIELDS =
            Set.of("type", "properties", "required");
    private static final Set<String> PARAMETER_PROPERTY_FIELDS = Set.of("type", "format");
    private static final Set<String> OUTPUT_FIELDS = Set.of("name", "type", "sensitive");
    private static final Set<String> OUTPUT_TYPES = Set.of(
            "string", "boolean", "integer", "number", "decimal", "date", "datetime");

    private final ObjectMapper objectMapper;

    public BiDatasetSchemaContract(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild()
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    public ValidatedSchemas validate(BiPublishedQuery query) {
        Objects.requireNonNull(query, "query");
        return validate(query.parameterSchemaSnapshot(), query.outputSchemaSnapshot());
    }

    public ValidatedSchemas validate(String parameterSchema, String outputSchema) {
        return new ValidatedSchemas(
                parameterDefinitions(parameterSchema), outputColumns(outputSchema));
    }

    public boolean compatible(BiScalar scalar, ParameterDefinition definition) {
        return scalar != null
                && scalar.type() != BiScalarType.NULL
                && scalar.type() == Objects.requireNonNull(definition, "definition").type();
    }

    public boolean declaresOffsetFreeDatetime(String outputSchema, String sourceColumn) {
        JsonNode root = parse(outputSchema, "outputSchema");
        if (!root.isArray() || sourceColumn == null) {
            return false;
        }
        for (JsonNode value : root) {
            if (value.isObject()
                    && text(value.get("name"), sourceColumn)
                    && value.get("type") != null
                    && value.get("type").isTextual()
                    && offsetFreeDatetimeMarker(value.get("type").textValue())) {
                return true;
            }
        }
        return false;
    }

    private static boolean offsetFreeDatetimeMarker(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim())
                || value.length() > 64) {
            return false;
        }
        String normalized = value.toUpperCase(Locale.ROOT).replace('-', '_');
        return "LOCAL_DATETIME".equals(normalized) || "TIMESTAMP".equals(normalized);
    }

    private Map<String, ParameterDefinition> parameterDefinitions(String source) {
        JsonNode root = parse(source, "parameterSchema");
        if (!root.isObject() || !fieldsAllowed(root, PARAMETER_ROOT_FIELDS)
                || !text(root.get("type"), "object")) {
            throw invalidSchema();
        }
        JsonNode properties = root.get("properties");
        if (properties != null && (!properties.isObject() || properties.size() > MAX_PARAMETERS)) {
            throw invalidSchema();
        }
        Set<String> required = required(root.get("required"));
        LinkedHashMap<String, ParameterDefinition> definitions = new LinkedHashMap<>();
        if (properties != null) {
            Iterator<Map.Entry<String, JsonNode>> fields = properties.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                requireName(field.getKey());
                JsonNode definition = field.getValue();
                if (!definition.isObject()
                        || !fieldsAllowed(definition, PARAMETER_PROPERTY_FIELDS)) {
                    throw invalidSchema();
                }
                definitions.put(field.getKey(), new ParameterDefinition(
                        parameterType(definition), required.contains(field.getKey())));
            }
        }
        if (!definitions.keySet().containsAll(required)) {
            throw invalidSchema();
        }
        return Map.copyOf(definitions);
    }

    private List<OutputColumn> outputColumns(String source) {
        JsonNode root = parse(source, "outputSchema");
        if (!root.isArray() || root.isEmpty() || root.size() > MAX_COLUMNS) {
            throw invalidSchema();
        }
        List<OutputColumn> columns = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (JsonNode value : root) {
            if (!value.isObject() || !fieldsAllowed(value, OUTPUT_FIELDS)) {
                throw invalidSchema();
            }
            String name = requiredText(value.get("name"));
            requireName(name);
            String type = requiredText(value.get("type"));
            if (!OUTPUT_TYPES.contains(type)
                    || (value.has("sensitive")
                    && (!value.get("sensitive").isBoolean()
                    || value.get("sensitive").booleanValue()))
                    || !names.add(name)) {
                throw invalidSchema();
            }
            columns.add(new OutputColumn(name, type));
        }
        return List.copyOf(columns);
    }

    private JsonNode parse(String source, String field) {
        Objects.requireNonNull(source, field);
        if (source.length() > MAX_SCHEMA_BYTES
                || source.getBytes(StandardCharsets.UTF_8).length > MAX_SCHEMA_BYTES) {
            throw invalidSchema();
        }
        try {
            JsonNode root = objectMapper.readTree(source);
            if (root == null) {
                throw invalidSchema();
            }
            requireDepth(root, 1);
            return root;
        } catch (JacksonException exception) {
            throw invalidSchema();
        } catch (RuntimeException exception) {
            throw exception;
        }
    }

    private static void requireDepth(JsonNode node, int depth) {
        if (depth > MAX_DEPTH) {
            throw invalidSchema();
        }
        node.iterator().forEachRemaining(child -> requireDepth(child, depth + 1));
    }

    private static Set<String> required(JsonNode node) {
        if (node == null) {
            return Set.of();
        }
        if (!node.isArray() || node.size() > MAX_PARAMETERS) {
            throw invalidSchema();
        }
        Set<String> names = new HashSet<>();
        for (JsonNode value : node) {
            String name = requiredText(value);
            requireName(name);
            if (!names.add(name)) {
                throw invalidSchema();
            }
        }
        return Set.copyOf(names);
    }

    private static BiScalarType parameterType(JsonNode definition) {
        String type = requiredText(definition.get("type"));
        JsonNode format = definition.get("format");
        if (format != null && (!format.isTextual() || !"string".equals(type))) {
            throw invalidSchema();
        }
        return switch (type) {
            case "string" -> {
                if (format == null) {
                    yield BiScalarType.STRING;
                }
                yield switch (format.textValue()) {
                    case "date" -> BiScalarType.DATE;
                    case "date-time" -> BiScalarType.INSTANT;
                    default -> throw invalidSchema();
                };
            }
            case "boolean" -> BiScalarType.BOOLEAN;
            case "integer" -> BiScalarType.INTEGER;
            case "number" -> BiScalarType.DECIMAL;
            default -> throw invalidSchema();
        };
    }

    private static boolean fieldsAllowed(JsonNode node, Set<String> allowed) {
        Iterator<String> names = node.propertyNames().iterator();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                return false;
            }
        }
        return true;
    }

    private static boolean text(JsonNode node, String expected) {
        return node != null && node.isTextual() && expected.equals(node.textValue());
    }

    private static String requiredText(JsonNode node) {
        if (node == null || !node.isTextual()) {
            throw invalidSchema();
        }
        return node.textValue();
    }

    private static void requireName(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim())
                || value.length() > MAX_NAME_LENGTH) {
            throw invalidSchema();
        }
    }

    private static IllegalArgumentException invalidSchema() {
        return new IllegalArgumentException("Dataset schema contract is invalid");
    }

    public record ValidatedSchemas(
            Map<String, ParameterDefinition> parameters,
            List<OutputColumn> columns
    ) {
        public ValidatedSchemas {
            parameters = Map.copyOf(parameters);
            columns = List.copyOf(columns);
        }
    }

    public record ParameterDefinition(BiScalarType type, boolean required) {
        public ParameterDefinition {
            Objects.requireNonNull(type, "type");
        }
    }

    public record OutputColumn(String name, String type) {
        public OutputColumn {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
        }
    }
}
