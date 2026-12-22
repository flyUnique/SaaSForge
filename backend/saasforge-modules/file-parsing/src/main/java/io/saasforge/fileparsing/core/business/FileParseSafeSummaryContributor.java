package io.saasforge.fileparsing.core.business;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Contributes bounded, non-sensitive display values under {@code safeSummary.business}.
 * SaaSForge-owned summary keys never pass through this extension point.
 */
@FunctionalInterface
public interface FileParseSafeSummaryContributor {

    int MAX_TOTAL_BYTES = 16 * 1024;
    int MAX_FIELD_BYTES = 4 * 1024;
    int MAX_ARRAY_LENGTH = 64;

    Set<String> RESERVED_ROOT_KEYS = Set.of(
            "requestid", "profilecode", "status", "qualityscore", "candidatecount",
            "acceptedcount", "rejectedcount", "failedcount", "inputcount", "groupcount", "completedat"
    );

    Set<String> SENSITIVE_KEYS = Set.of(
            "candidate", "payload", "content", "filecontent", "accountno", "bankaccount",
            "identity", "idnumber", "passportno", "cardno", "ocrraw", "airaw", "providerrawbody"
    );

    Map<String, Object> contribute(JsonNode candidate);

    static FileParseSafeSummaryContributor empty() {
        return candidate -> Map.of();
    }

    static Map<String, Object> validate(ObjectMapper objectMapper, Map<String, Object> values) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Map<String, Object> required = values == null ? Map.of() : values;
        Map<String, Object> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : required.entrySet()) {
            String key = requireSafeKey(entry.getKey());
            Object value = normalizeValue(entry.getValue(), key);
            if (value == null) {
                continue;
            }
            if (jsonSize(objectMapper, value) > MAX_FIELD_BYTES) {
                throw new IllegalArgumentException("safe summary field exceeds 4 KiB: " + key);
            }
            normalized.put(key, value);
        }
        Map<String, Object> result = Map.copyOf(normalized);
        if (jsonSize(objectMapper, result) > MAX_TOTAL_BYTES) {
            throw new IllegalArgumentException("safe summary business namespace exceeds 16 KiB");
        }
        return result;
    }

    static String requireSafeKey(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > 128) {
            throw new IllegalArgumentException("safe summary field name must be trimmed and at most 128 characters");
        }
        String normalized = normalizeKey(value);
        if (RESERVED_ROOT_KEYS.contains(normalized)) {
            throw new IllegalArgumentException("business summary cannot declare saasforge key: " + value);
        }
        if (SENSITIVE_KEYS.contains(normalized)
                || normalized.endsWith("ciphertext")
                || normalized.endsWith("nonce")
                || normalized.endsWith("secret")
                || normalized.endsWith("password")
                || normalized.endsWith("token")) {
            throw new IllegalArgumentException("sensitive field is not allowed in safe summary: " + value);
        }
        return value;
    }

    private static Object normalizeValue(Object value, String key) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            return trimmed;
        }
        if (value instanceof Boolean || value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long
                || value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal) {
            return value;
        }
        if (value instanceof Float number) {
            if (!Float.isFinite(number)) throw new IllegalArgumentException("safe summary number must be finite: " + key);
            return number;
        }
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) throw new IllegalArgumentException("safe summary number must be finite: " + key);
            return number;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> items = new ArrayList<>();
            for (Object item : iterable) {
                if (items.size() == MAX_ARRAY_LENGTH) {
                    throw new IllegalArgumentException("safe summary array exceeds 64 items: " + key);
                }
                Object normalized = normalizeScalar(item, key);
                if (normalized != null) items.add(normalized);
            }
            return List.copyOf(items);
        }
        throw new IllegalArgumentException("safe summary values must be JSON scalars or scalar arrays: " + key);
    }

    private static Object normalizeScalar(Object value, String key) {
        if (value instanceof Iterable<?> || value instanceof Map<?, ?> || value instanceof JsonNode) {
            throw new IllegalArgumentException("safe summary arrays can contain only scalars: " + key);
        }
        return normalizeValue(value, key);
    }

    private static int jsonSize(ObjectMapper objectMapper, Object value) {
        try {
            return objectMapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8).length;
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("safe summary value cannot be serialized", exception);
        }
    }

    private static String normalizeKey(String value) {
        return value.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    }
}
