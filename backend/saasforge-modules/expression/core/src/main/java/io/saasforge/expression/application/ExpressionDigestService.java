package io.saasforge.expression.application;

import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ExpressionDigestService {
    static final int MAX_CANONICAL_NUMBER_CHARACTERS = 65536;

    public String normalizedExpressionDigest(String canonicalSource) {
        return sha256(canonicalSource);
    }

    public String functionRegistryDigest(Set<String> functions) {
        return sha256(functions);
    }

    public String contextSchemaDigest(ExpressionContextSchema schema) {
        List<Map<String, Object>> fields = schema.fields().stream()
                .map(this::schemaFieldValues)
                .toList();
        return sha256(Map.of("schemaVersion", schema.schemaVersion(), "fields", fields));
    }

    public String policyDigest(ExpressionPolicy policy) {
        return sha256(Map.of(
                "securityProfileVersion", policy.securityProfileVersion(),
                "trustLevel", policy.trustLevel().name(),
                "allowedVariableRoots", policy.allowedVariableRoots(),
                "allowedFunctions", policy.allowedFunctions(),
                "hardLimits", hardLimitValues(policy)));
    }

    public String sha256(Object value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalJson(value).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder("sha256:");
            for (byte valueByte : digest) {
                hex.append(String.format("%02x", valueByte));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public String canonicalJson(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean booleanValue) {
            return booleanValue.toString();
        }
        if (value instanceof Number number) {
            return canonicalNumber(number);
        }
        if (value instanceof String stringValue) {
            return quote(stringValue);
        }
        if (value instanceof Map<?, ?> map) {
            return map.keySet().stream()
                    .map(ExpressionDigestService::requireStringKey)
                    .sorted()
                    .map(key -> quote(key) + ":" + canonicalJson(map.get(key)))
                    .collect(java.util.stream.Collectors.joining(",", "{", "}"));
        }
        if (value instanceof List<?> list) {
            return list.stream().map(this::canonicalJson)
                    .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        }
        if (value instanceof Set<?> set) {
            return set.stream().map(this::canonicalJson).sorted()
                    .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        }
        throw new IllegalArgumentException("Only JSON-safe values can be canonicalized");
    }

    private Map<String, Object> schemaFieldValues(ExpressionSchemaField field) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("path", field.path());
        values.put("type", field.type().name());
        values.put("elementType", field.elementType() == null ? null : field.elementType().name());
        values.put("nullable", field.nullable());
        values.put("required", field.required());
        values.put("dataClassification", field.dataClassification());
        return java.util.Collections.unmodifiableMap(values);
    }

    private Map<String, Object> hardLimitValues(ExpressionPolicy policy) {
        var limits = policy.hardLimits();
        return Map.ofEntries(
                Map.entry("sourceBytes", limits.sourceBytes()),
                Map.entry("tokenCount", limits.tokenCount()),
                Map.entry("astNodes", limits.astNodes()),
                Map.entry("astDepth", limits.astDepth()),
                Map.entry("contextBytes", limits.contextBytes()),
                Map.entry("contextDepth", limits.contextDepth()),
                Map.entry("collectionEntries", limits.collectionEntries()),
                Map.entry("stringBytes", limits.stringBytes()),
                Map.entry("aviatorLoopCount", limits.aviatorLoopCount()),
                Map.entry("aviatorTimeoutMs", limits.aviatorTimeout().toMillis()),
                Map.entry("evaluationDeadlineMs", limits.evaluationDeadline().toMillis()),
                Map.entry("compileDeadlineMs", limits.compileDeadline().toMillis()));
    }

    static long plainNumberLength(BigDecimal number) {
        long digits = number.precision();
        long scale = number.scale();
        long magnitudeLength;
        if (scale < 0) {
            magnitudeLength = digits - scale;
        } else if (scale == 0) {
            magnitudeLength = digits;
        } else if (digits > scale) {
            magnitudeLength = digits + 1;
        } else {
            magnitudeLength = scale + 2;
        }
        return magnitudeLength + (number.signum() < 0 ? 1 : 0);
    }

    private static String canonicalNumber(Number number) {
        BigDecimal normalized = JsonNumberNormalizer.normalize(number);
        if (plainNumberLength(normalized) > MAX_CANONICAL_NUMBER_CHARACTERS) {
            throw new IllegalArgumentException("Expanded numeric representation exceeds the safety bound");
        }
        return normalized.toPlainString();
    }

    private static String requireStringKey(Object key) {
        if (!(key instanceof String stringKey)) {
            throw new IllegalArgumentException("JSON object keys must be strings");
        }
        return stringKey;
    }

    private static String quote(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 2).append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (Character.isHighSurrogate(character)) {
                        if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                            throw new IllegalArgumentException("Strings must not contain unpaired surrogates");
                        }
                        escaped.append(character).append(value.charAt(++index));
                    } else if (Character.isLowSurrogate(character)) {
                        throw new IllegalArgumentException("Strings must not contain unpaired surrogates");
                    } else if (character < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.append('"').toString();
    }
}
