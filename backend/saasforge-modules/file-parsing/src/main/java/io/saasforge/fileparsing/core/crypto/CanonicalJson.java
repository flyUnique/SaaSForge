package io.saasforge.fileparsing.core.crypto;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class CanonicalJson {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private CanonicalJson() {
    }

    public static String toCanonicalString(JsonNode node) {
        if (node == null) {
            throw new IllegalArgumentException("json node must not be null");
        }
        StringBuilder builder = new StringBuilder();
        appendCanonical(node, builder);
        return builder.toString();
    }

    public static byte[] toCanonicalBytes(JsonNode node) {
        return toCanonicalString(node).getBytes(StandardCharsets.UTF_8);
    }

    public static String sha256Hex(JsonNode node) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(toCanonicalBytes(node)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest is unavailable", ex);
        }
    }

    private static void appendCanonical(JsonNode node, StringBuilder builder) {
        if (node.isObject()) {
            appendObject(node, builder);
            return;
        }
        if (node.isArray()) {
            appendArray(node, builder);
            return;
        }
        if (node.isTextual()) {
            appendQuoted(node.textValue(), builder);
            return;
        }
        if (node.isNumber()) {
            builder.append(canonicalNumber(node));
            return;
        }
        if (node.isBoolean()) {
            builder.append(node.booleanValue() ? "true" : "false");
            return;
        }
        if (node.isNull()) {
            builder.append("null");
            return;
        }
        throw new IllegalArgumentException("unsupported JSON node type for canonicalization: " + node.getNodeType());
    }

    private static void appendObject(JsonNode node, StringBuilder builder) {
        builder.append('{');
        Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
        List<Map.Entry<String, JsonNode>> ordered = new ArrayList<>();
        fields.forEachRemaining(ordered::add);
        ordered.sort(Comparator.comparing(Map.Entry::getKey));
        for (int index = 0; index < ordered.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            Map.Entry<String, JsonNode> field = ordered.get(index);
            appendQuoted(field.getKey(), builder);
            builder.append(':');
            appendCanonical(field.getValue(), builder);
        }
        builder.append('}');
    }

    private static void appendArray(JsonNode node, StringBuilder builder) {
        builder.append('[');
        for (int index = 0; index < node.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            appendCanonical(node.get(index), builder);
        }
        builder.append(']');
    }

    private static void appendQuoted(String value, StringBuilder builder) {
        try {
            builder.append(OBJECT_MAPPER.writeValueAsString(value));
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("text value cannot be JSON quoted", ex);
        }
    }

    private static String canonicalNumber(JsonNode node) {
        if (node.isIntegralNumber()) {
            return node.bigIntegerValue().toString();
        }
        BigDecimal normalized = node.decimalValue().stripTrailingZeros();
        if (normalized.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        return normalized.toPlainString();
    }
}
