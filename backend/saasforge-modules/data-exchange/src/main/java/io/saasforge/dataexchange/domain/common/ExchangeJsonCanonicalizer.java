package io.saasforge.dataexchange.domain.common;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class ExchangeJsonCanonicalizer {

    private static final ObjectMapper OBJECT_MAPPER = tools.jackson.databind.json.JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
            .nodeFactory(JsonNodeFactory.instance).build();

    private ExchangeJsonCanonicalizer() {
    }

    public static String canonicalObject(String json, String name) {
        JsonNode node = parse(json, name);
        if (!node.isObject()) {
            throw new IllegalArgumentException(name + " must be a JSON object");
        }
        return write(sortRecursively(node), name);
    }

    public static String canonicalObjectOrArray(String json, String name) {
        JsonNode node = parse(json, name);
        if (!node.isObject() && !node.isArray()) {
            throw new IllegalArgumentException(name + " must be a JSON object or array");
        }
        return write(sortRecursively(node), name);
    }

    private static JsonNode parse(String json, String name) {
        Objects.requireNonNull(json, name);
        if (json.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        try {
            return OBJECT_MAPPER.readTree(json);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(name + " must be valid JSON", exception);
        }
    }

    private static JsonNode sortRecursively(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = OBJECT_MAPPER.createObjectNode();
            List<String> names = new ArrayList<>();
            node.propertyNames().iterator().forEachRemaining(names::add);
            names.sort(Comparator.naturalOrder());
            for (String name : names) {
                sorted.set(name, sortRecursively(node.get(name)));
            }
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode sorted = OBJECT_MAPPER.createArrayNode();
            node.forEach(value -> sorted.add(sortRecursively(value)));
            return sorted;
        }
        if (node.isNumber()) {
            BigDecimal value = node.isIntegralNumber()
                    ? new BigDecimal(node.bigIntegerValue())
                    : node.decimalValue();
            value = value.stripTrailingZeros();
            if (value.signum() == 0) {
                value = BigDecimal.ZERO;
            }
            return OBJECT_MAPPER.getNodeFactory().numberNode(value);
        }
        return node.deepCopy();
    }

    private static String write(JsonNode node, String name) {
        try {
            return OBJECT_MAPPER.writeValueAsString(node);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(name + " cannot be canonicalized", exception);
        }
    }
}
