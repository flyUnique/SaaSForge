package io.saasforge.fileparsing.core.stage;

import io.saasforge.common.json.JsonValues;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class FileParseStageContractValidation {

    static final String CONTRACT_VERSION = "file-parse-stage/v3";
    static final int MAXIMUM_PAGES_CEILING = 20;
    static final int MAXIMUM_ARTIFACTS_CEILING = 64;
    static final long MAXIMUM_BYTES_CEILING = 20L * 1024L * 1024L;
    static final long TIMEOUT_SECONDS_CEILING = 5L * 60L;

    private static final String SHA_256_PATTERN = "[0-9a-f]{64}";
    private static final String DIGEST_PATTERN = "sha256:" + SHA_256_PATTERN;
    private static final Set<String> FORBIDDEN_FIELD_TOKENS = Set.of(
            "callbacktoken",
            "candidateplaintext",
            "originalfilename",
            "permanenturl",
            "endpoint",
            "prompt",
            "secret",
            "token",
            "ocrtext"
    );
    private static final Set<String> INVOCATION_FORBIDDEN_FIELD_TOKENS = Set.of(
            "model",
            "provider"
    );

    private FileParseStageContractValidation() {
    }

    static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1L) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    static int requirePositiveInt(int value, String fieldName) {
        if (value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    static long requirePositiveLong(long value, String fieldName) {
        if (value < 1L) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    static long requireNonNegativeLong(long value, String fieldName) {
        if (value < 0L) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return value;
    }

    static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    static String requireContentType(String value, String fieldName) {
        requireText(value, fieldName);
        String normalized = value.toLowerCase(Locale.ROOT);
        if (!normalized.equals(value)) {
            throw new IllegalArgumentException(fieldName + " must be lowercase");
        }
        if (!normalized.contains("/") || normalized.startsWith("/") || normalized.endsWith("/")) {
            throw new IllegalArgumentException(fieldName + " must be a MIME type");
        }
        return value;
    }

    static String requireSafeFilename(String value, String fieldName) {
        requireText(value, fieldName);
        if (value.contains("/") || value.contains("\\") || value.contains("..")) {
            throw new IllegalArgumentException(fieldName + " must be a server-generated safe filename");
        }
        return value;
    }

    static String requireSha256(String value, String fieldName) {
        requireText(value, fieldName);
        if (!value.matches(SHA_256_PATTERN)) {
            throw new IllegalArgumentException(fieldName + " must be a lowercase SHA-256 hex value");
        }
        return value;
    }

    static String requireOutputDigest(String value, String fieldName) {
        requireText(value, fieldName);
        if (!value.matches(DIGEST_PATTERN)) {
            throw new IllegalArgumentException(fieldName + " must be a sha256 digest");
        }
        return value;
    }

    static URI requireHttpUri(URI value, String fieldName) {
        if (value == null || !value.isAbsolute()) {
            throw new IllegalArgumentException(fieldName + " must be an absolute URI");
        }
        String scheme = value.getScheme() == null ? "" : value.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw new IllegalArgumentException(fieldName + " must use http or https");
        }
        if (value.getUserInfo() != null) {
            throw new IllegalArgumentException(fieldName + " must not contain user info");
        }
        return value;
    }

    static Instant requireInstant(Instant value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
        return value;
    }

    static void requireDeadlineWithinProfile(
            Instant issuedAt,
            Instant deadlineAt,
            FileParseResourceProfile resourceProfile
    ) {
        requireInstant(issuedAt, "issuedAt");
        requireInstant(deadlineAt, "deadlineAt");
        if (!deadlineAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("deadlineAt must be after issuedAt");
        }
        if (Duration.between(issuedAt, deadlineAt).getSeconds() > resourceProfile.timeoutSeconds()) {
            throw new IllegalArgumentException("deadlineAt exceeds resourceProfile timeout");
        }
    }

    static Map<String, String> copyStringMap(Map<String, String> source, String fieldName) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : source.entrySet()) {
            copy.put(
                    requireText(entry.getKey(), fieldName + " key"),
                    requireText(entry.getValue(), fieldName + " value")
            );
        }
        return Map.copyOf(copy);
    }

    static List<String> copyStringList(List<String> source, String fieldName) {
        if (source == null || source.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must not be empty");
        }
        return source.stream()
                .map(value -> requireContentType(value, fieldName + " value"))
                .toList();
    }

    static Map<String, Object> copySafeObjectMap(Map<String, Object> source, String fieldName, boolean allowUrls) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = JsonValues.immutableJsonMap(source, fieldName);
        for (Map.Entry<String, Object> entry : copy.entrySet()) {
            String key = requireText(entry.getKey(), fieldName + " key");
            rejectUnsafeFieldName(key, fieldName, allowUrls);
            rejectUnsafeValue(entry.getValue(), fieldName + "." + key, allowUrls);
        }
        return copy;
    }

    static Map<String, Object> copyInvocationSafeObjectMap(
            Map<String, Object> source,
            String fieldName,
            boolean allowUrls
    ) {
        Map<String, Object> copy = copySafeObjectMap(source, fieldName, allowUrls);
        rejectInvocationOnlyUnsafeFields(copy, fieldName);
        return copy;
    }

    static void rejectUnsafeCompletionValue(Object value, String path) {
        rejectUnsafeValue(value, path, false);
    }

    private static void rejectUnsafeValue(Object value, String path, boolean allowUrls) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                rejectUnsafeFieldName(key, path, allowUrls);
                rejectUnsafeValue(entry.getValue(), path + "." + key, allowUrls);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                rejectUnsafeValue(item, path + "[" + index + "]", allowUrls);
                index++;
            }
            return;
        }
        if (!allowUrls && value instanceof String text) {
            String normalized = text.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
                throw new IllegalArgumentException("forbidden URL in " + path);
            }
        }
    }

    private static void rejectUnsafeFieldName(String fieldName, String path, boolean allowUrls) {
        String normalized = fieldName.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
        for (String forbidden : FORBIDDEN_FIELD_TOKENS) {
            if (normalized.equals(forbidden) || normalized.contains(forbidden)) {
                throw new IllegalArgumentException("forbidden field in " + path + ": " + fieldName);
            }
        }
        if (!allowUrls && (normalized.endsWith("url") || normalized.endsWith("uri"))) {
            throw new IllegalArgumentException("forbidden URL field in " + path + ": " + fieldName);
        }
    }

    private static void rejectInvocationOnlyUnsafeFields(Object value, String path) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                String normalized = key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
                for (String forbidden : INVOCATION_FORBIDDEN_FIELD_TOKENS) {
                    if (normalized.equals(forbidden) || normalized.contains(forbidden)) {
                        throw new IllegalArgumentException("forbidden field in " + path + ": " + key);
                    }
                }
                rejectInvocationOnlyUnsafeFields(entry.getValue(), path + "." + key);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                rejectInvocationOnlyUnsafeFields(item, path + "[" + index + "]");
                index++;
            }
        }
    }
}
