package io.saasforge.dataexchange.application.export;

import io.saasforge.common.json.LongValueContract;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ExportJobPayload(
        Long templateVersionId,
        String templateDigest,
        Long queryVersionId,
        String queryDigest,
        Long dataSourceVersionId,
        String dataSourceDigest,
        String executionStampDigest,
        String outputFormat,
        Map<String, Object> parameters
) {

    public ExportJobPayload {
        requirePositive(templateVersionId, "templateVersionId");
        templateDigest = requireText(templateDigest, "templateDigest");
        requirePositive(queryVersionId, "queryVersionId");
        queryDigest = requireText(queryDigest, "queryDigest");
        requirePositive(dataSourceVersionId, "dataSourceVersionId");
        dataSourceDigest = requireText(dataSourceDigest, "dataSourceDigest");
        io.saasforge.dataexchange.domain.common.ExchangeContentDigest.requireLowercaseSha256(executionStampDigest, "executionStampDigest");
        outputFormat = requireText(outputFormat, "outputFormat");
        parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters must not be null"));
    }

    public Map<String, Object> toPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateVersionId", templateVersionId.toString());
        payload.put("templateDigest", templateDigest);
        payload.put("queryVersionId", queryVersionId.toString());
        payload.put("queryDigest", queryDigest);
        payload.put("dataSourceVersionId", dataSourceVersionId.toString());
        payload.put("dataSourceDigest", dataSourceDigest);
        payload.put("executionStampDigest", executionStampDigest);
        payload.put("outputFormat", outputFormat);
        payload.put("parameters", parameters);
        return Map.copyOf(payload);
    }

    public static ExportJobPayload fromPayload(Map<String, Object> payload) {
        Objects.requireNonNull(payload, "payload must not be null");
        return new ExportJobPayload(
                requireLong(payload, "templateVersionId"),
                requireString(payload, "templateDigest"),
                requireLong(payload, "queryVersionId"),
                requireString(payload, "queryDigest"),
                requireLong(payload, "dataSourceVersionId"),
                requireString(payload, "dataSourceDigest"),
                requireString(payload, "executionStampDigest"),
                requireString(payload, "outputFormat"),
                requireParameters(payload.get("parameters"))
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> requireParameters(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("parameters must be an object");
        }
        return Map.copyOf((Map<String, Object>) map);
    }

    private static Long requireLong(Map<String, Object> payload, String key) {
        return LongValueContract.positiveString(payload.get(key), key);
    }

    private static String requireString(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return requireText(text, key);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
