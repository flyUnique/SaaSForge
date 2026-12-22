package io.saasforge.bi.domain.dashboard;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record BiDashboardRendererSpec(
        BiDashboardRendererType rendererType,
        String rendererKey,
        String rendererConfigPayload
) {

    public static final int MAX_RENDERER_KEY_LENGTH = 64;
    public static final int MAX_RENDERER_CONFIG_BYTES = 16 * 1024;

    private static final ObjectMapper OBJECT_MAPPER = tools.jackson.databind.json.JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
            .nodeFactory(JsonNodeFactory.instance).build();

    public BiDashboardRendererSpec {
        Objects.requireNonNull(rendererType, "rendererType");
        if (rendererType == BiDashboardRendererType.GRID) {
            if (rendererKey != null) {
                throw new IllegalArgumentException("GRID renderer must not have rendererKey");
            }
            rendererConfigPayload = canonicalConfigOrDefault(rendererConfigPayload);
            if (!"{}".equals(rendererConfigPayload)) {
                throw new IllegalArgumentException(
                        "GRID renderer must not have rendererConfigPayload");
            }
        } else {
            rendererKey = BiContractSupport.requireCode(rendererKey, "rendererKey");
            if (rendererKey.length() > MAX_RENDERER_KEY_LENGTH) {
                throw new IllegalArgumentException(
                        "rendererKey must not exceed 64 characters");
            }
            rendererConfigPayload = canonicalConfigOrDefault(rendererConfigPayload);
        }
        if (rendererConfigPayload.getBytes(StandardCharsets.UTF_8).length
                > MAX_RENDERER_CONFIG_BYTES) {
            throw new IllegalArgumentException(
                    "rendererConfigPayload must not exceed 16384 bytes");
        }
    }

    public static BiDashboardRendererSpec grid() {
        return new BiDashboardRendererSpec(BiDashboardRendererType.GRID, null, "{}");
    }

    public static BiDashboardRendererSpec custom(String rendererKey, String rendererConfigPayload) {
        return new BiDashboardRendererSpec(
                BiDashboardRendererType.CUSTOM, rendererKey, rendererConfigPayload);
    }

    public boolean gridRenderer() {
        return rendererType == BiDashboardRendererType.GRID;
    }

    private static String canonicalConfigOrDefault(String value) {
        if (value == null) {
            return "{}";
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(value);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException(
                        "rendererConfigPayload must be a JSON object");
            }
            return OBJECT_MAPPER.writeValueAsString(sortRecursively(root));
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(
                    "rendererConfigPayload is malformed or unsupported", exception);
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
}
