package io.saasforge.contract.application;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractSignFieldDefinition;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ContractTemplatePreviewJobPayload(
        String templateId,
        String versionId,
        long versionNo,
        String documentTemplateId,
        String documentRevisionId,
        String documentMappingId,
        Map<String, Object> sampleData,
        List<ContractSignFieldDefinition> signFields,
        String inputHash
) {

    private static final int MAX_JSON_DEPTH = 64;
    private static final Set<String> PAYLOAD_KEYS = Set.of(
            "templateId", "versionId", "versionNo", "documentTemplateId", "documentRevisionId", "documentMappingId",
            "sampleData", "signFields", "inputHash"
    );

    public ContractTemplatePreviewJobPayload {
        templateId = positiveId(templateId, "templateId");
        versionId = positiveId(versionId, "versionId");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        documentTemplateId = positiveId(documentTemplateId, "documentTemplateId");
        documentRevisionId = positiveId(documentRevisionId, "documentRevisionId");
        documentMappingId = positiveId(documentMappingId, "documentMappingId");
        sampleData = immutableJsonObject(sampleData);
        signFields = immutableSignFields(signFields);
        if (inputHash == null || !inputHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("inputHash must be a lowercase SHA-256");
        }
    }

    public static Map<String, Object> immutableJsonObject(Map<String, Object> source) {
        Objects.requireNonNull(source, "sampleData must not be null");
        return immutableObject(source, 0);
    }

    public static ContractTemplatePreviewJobPayload fromAsyncPayload(
            ObjectMapper objectMapper,
            Map<String, Object> source
    ) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Map<String, Object> required = Objects.requireNonNull(source, "source must not be null");
        if (!required.keySet().equals(PAYLOAD_KEYS)) {
            throw new IllegalArgumentException("preview payload must contain exactly the approved keys");
        }
        Object versionValue = required.get("versionNo");
        if (!(versionValue instanceof Number number)) {
            throw new IllegalArgumentException("versionNo must be a number");
        }
        long versionNo;
        try {
            versionNo = new BigDecimal(number.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException("versionNo must be an integer", exception);
        }
        if (!(required.get("sampleData") instanceof Map<?, ?> rawSample)) {
            throw new IllegalArgumentException("sampleData must be an object");
        }
        Map<String, Object> sampleData = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawSample.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("sampleData keys must be strings");
            }
            sampleData.put(key, entry.getValue());
        }
        List<ContractSignFieldDefinition> signFields;
        try {
            signFields = objectMapper.convertValue(
                    required.get("signFields"),
                    new TypeReference<List<ContractSignFieldDefinition>>() { }
            );
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("signFields are invalid", exception);
        }
        return new ContractTemplatePreviewJobPayload(
                requireString(required.get("templateId"), "templateId"),
                requireString(required.get("versionId"), "versionId"),
                versionNo,
                requireString(required.get("documentTemplateId"), "documentTemplateId"),
                requireString(required.get("documentRevisionId"), "documentRevisionId"),
                requireString(required.get("documentMappingId"), "documentMappingId"),
                sampleData,
                signFields,
                requireString(required.get("inputHash"), "inputHash")
        );
    }

    public Map<String, Object> toAsyncPayload(ObjectMapper objectMapper) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("templateId", templateId);
        result.put("versionId", versionId);
        result.put("versionNo", versionNo);
        result.put("documentTemplateId", documentTemplateId);
        result.put("documentRevisionId", documentRevisionId);
        result.put("documentMappingId", documentMappingId);
        result.put("sampleData", sampleData);
        result.put("signFields", objectMapper.convertValue(signFields, Object.class));
        result.put("inputHash", inputHash);
        return immutableJsonObject(result);
    }

    @Override
    public String toString() {
        return "ContractTemplatePreviewJobPayload[versionNo=" + versionNo
                + ", sampleData=<redacted>, signFields=<redacted>, inputHash=<redacted>]";
    }

    private static List<ContractSignFieldDefinition> immutableSignFields(
            List<ContractSignFieldDefinition> fields
    ) {
        List<ContractSignFieldDefinition> copied = List.copyOf(Objects.requireNonNull(
                fields, "signFields must not be null"));
        copied.forEach(field -> Objects.requireNonNull(field, "signField must not be null"));
        return copied;
    }

    private static Map<String, Object> immutableObject(Map<?, ?> source, int depth) {
        requireDepth(depth);
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("JSON object keys must be strings");
            }
            copy.put(key, immutableJsonValue(entry.getValue(), depth + 1));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Object immutableJsonValue(Object value, int depth) {
        requireDepth(depth);
        if (value == null || value instanceof String || value instanceof Boolean
                || value instanceof BigDecimal || value instanceof BigInteger
                || value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof Float || value instanceof Double) {
            if (value instanceof Double doubleValue && !Double.isFinite(doubleValue)
                    || value instanceof Float floatValue && !Float.isFinite(floatValue)) {
                throw new IllegalArgumentException("JSON numbers must be finite");
            }
            return value;
        }
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof Map<?, ?> map) {
            return immutableObject(map, depth);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(immutableJsonValue(element, depth + 1));
            }
            return Collections.unmodifiableList(copy);
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<Object> copy = new ArrayList<>(length);
            for (int index = 0; index < length; index++) {
                copy.add(immutableJsonValue(Array.get(value, index), depth + 1));
            }
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException("sampleData contains a non-JSON value");
    }

    private static void requireDepth(int depth) {
        if (depth > MAX_JSON_DEPTH) {
            throw new IllegalArgumentException("sampleData exceeds the JSON nesting limit");
        }
    }

    private static String positiveId(String value, String name) {
        if (value == null || !value.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException(name + " must be a positive identifier");
        }
        try {
            Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a positive Long identifier", exception);
        }
        return value;
    }

    private static String requireString(Object value, String name) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(name + " must be a string");
        }
        return text;
    }
}
