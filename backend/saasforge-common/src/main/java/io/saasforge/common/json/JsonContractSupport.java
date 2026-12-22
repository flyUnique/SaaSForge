package io.saasforge.common.json;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Creates independent JSON contract parsers; callers own their mapper and declared payload budget. */
public final class JsonContractSupport {
    private static final ObjectMapper WRITER = new tools.jackson.databind.json.JsonMapper();
    private JsonContractSupport() { }

    public static JsonMapper strictMapper() {
        return configure(JsonMapper.builder(boundedFactory())).build();
    }

    /** Parses a bounded transport contract without exposing rejected values in errors. */
    public static <T> T readContract(tools.jackson.databind.JsonNode tree, Class<T> type) {
        try {
            return strictMapper().treeToValue(java.util.Objects.requireNonNull(tree), type);
        } catch (tools.jackson.core.JacksonException rejected) {
            throw new IllegalArgumentException("Invalid JSON contract fields or types");
        }
    }

    public static JsonMapper strictCopy(ObjectMapper prototype) {
        java.util.Objects.requireNonNull(prototype, "prototype");
        var builder = JsonMapper.builder(boundedFactory()).addModules(prototype.registeredModules());
        for (var feature : MapperFeature.values()) builder.configure(feature, prototype.isEnabled(feature));
        for (var feature : tools.jackson.databind.SerializationFeature.values()) builder.configure(feature, prototype.isEnabled(feature));
        for (var feature : DeserializationFeature.values()) builder.configure(feature, prototype.isEnabled(feature));
        return configure(builder).build();
    }

    private static tools.jackson.core.json.JsonFactory boundedFactory() {
        return tools.jackson.core.json.JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(128).build()).build();
    }

    /** Exact JSON value canonicalization, including integral exponent forms after PostgreSQL JSONB round trips. */
    public static String canonicalJson(tools.jackson.databind.JsonNode value) {
        StringBuilder result = new StringBuilder();
        append(java.util.Objects.requireNonNull(value), result, 0);
        return result.toString();
    }

    /** Stable immutable JSON value semantics across programmatic values and PostgreSQL JSONB reads. */
    public static tools.jackson.databind.JsonNode canonicalTree(tools.jackson.databind.JsonNode value) {
        try { return strictMapper().readTree(canonicalJson(value)); }
        catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalArgumentException("JSON value exceeds the current contract", exception);
        }
    }

    /** Immutable JSON map with exact, canonical numeric values for native snapshots. */
    public static java.util.Map<String, Object> canonicalImmutableMap(java.util.Map<?, ?> value, String name) {
        var validated = JsonValues.immutableJsonMap(value, name);
        var mapper = strictMapper();
        var tree = canonicalTree(mapper.valueToTree(validated));
        return JsonValues.immutableJsonMap(mapper.convertValue(tree,
                new tools.jackson.core.type.TypeReference<java.util.Map<String, Object>>() { }), name);
    }

    private static void append(tools.jackson.databind.JsonNode value, StringBuilder result, int depth) {
        if (depth > 128) throw new IllegalArgumentException("JSON depth exceeds the contract budget");
        if (value.isObject()) {
            result.append('{');
            boolean first = true;
            for (var entry : value.properties().stream().sorted(java.util.Map.Entry.comparingByKey()).toList()) {
                if (!first) result.append(',');
                first = false;
                result.append(quote(entry.getKey())).append(':');
                append(entry.getValue(), result, depth + 1);
            }
            result.append('}');
        } else if (value.isArray()) {
            result.append('[');
            boolean first = true;
            for (var item : value) {
                if (!first) result.append(',');
                first = false; append(item, result, depth + 1);
            }
            result.append(']');
        } else if (value.isTextual()) result.append(quote(value.textValue()));
        else if (value.isIntegralNumber()) result.append(value.bigIntegerValue());
        else if (value.isFloatingPointNumber()) {
            var decimal = value.decimalValue();
            if (decimal.signum() == 0) {
                result.append('0');
            } else {
                long scale = decimal.scale();
                long precision = decimal.precision();
                long length = scale <= 0 ? precision - scale
                        : scale < precision ? precision + 1 : scale + 2;
                if (decimal.signum() < 0) length++;
                if (length > 1_048_576) throw new IllegalArgumentException("JSON number exceeds the contract budget");
                result.append(decimal.stripTrailingZeros().toPlainString());
            }
        } else if (value.isBoolean()) result.append(value.booleanValue());
        else if (value.isNull()) result.append("null");
        else throw new IllegalArgumentException("Unsupported JSON contract value");
    }

    private static String quote(String value) {
        try { return WRITER.writeValueAsString(value); }
        catch (tools.jackson.core.JacksonException exception) { throw new IllegalArgumentException("Invalid JSON string", exception); }
    }

    private static JsonMapper.Builder configure(JsonMapper.Builder builder) {
        return builder.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(tools.jackson.databind.cfg.EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .withCoercionConfig(tools.jackson.databind.type.LogicalType.Textual, textual -> {
                    for (var shape : java.util.List.of(tools.jackson.databind.cfg.CoercionInputShape.Integer,
                            tools.jackson.databind.cfg.CoercionInputShape.Float, tools.jackson.databind.cfg.CoercionInputShape.Boolean)) {
                        textual.setCoercion(shape, tools.jackson.databind.cfg.CoercionAction.Fail);
                    }
                });
    }
}
