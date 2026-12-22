package io.saasforge.app.contract.web;

import io.saasforge.app.web.support.SensitiveReferenceFields;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class ContractWebMapper {

    private final ObjectMapper objectMapper;

    ContractWebMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    <T> T read(JsonNode node, Class<T> type) {
        requireObject(node);
        rejectForbiddenFields(node);
        try {
            return objectMapper.treeToValue(node, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid contract request", ex);
        }
    }

    String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid contract request payload", ex);
        }
    }

    static Long optionalId(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return positiveLong(value, field);
    }

    static Long requiredId(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must be a positive string ID");
        }
        return positiveLong(value, field);
    }

    static long requiredVersion(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("versionNo must be a non-negative string");
        }
        try {
            long version = Long.parseLong(value);
            if (version < 0) {
                throw new IllegalArgumentException("versionNo must be a non-negative string");
            }
            return version;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("versionNo must be a non-negative string", ex);
        }
    }

    private static Long positiveLong(String value, String field) {
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw new IllegalArgumentException(field + " must be a positive string ID");
            }
            return id;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(field + " must be a positive string ID", ex);
        }
    }

    private static void requireObject(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("contract request must be a JSON object");
        }
    }

    private static void rejectForbiddenFields(JsonNode node) {
        if (node.isObject()) {
            node.properties().iterator().forEachRemaining(entry -> {
                if (SensitiveReferenceFields.isProtectedRequestField(entry.getKey())) {
                    throw new IllegalArgumentException("field " + entry.getKey() + " is not allowed");
                }
                if (requiresStringValue(entry.getKey())
                        && !entry.getValue().isNull()
                        && !entry.getValue().isTextual()) {
                    throw new IllegalArgumentException("field " + entry.getKey() + " must be a JSON string");
                }
                rejectForbiddenFields(entry.getValue());
            });
            return;
        }
        if (node.isArray()) {
            node.iterator().forEachRemaining(ContractWebMapper::rejectForbiddenFields);
        }
    }

    private static boolean requiresStringValue(String field) {
        return field.equals("id") || field.equals("versionNo") || field.equals("bizId")
                || field.equals("refId") || field.endsWith("Id");
    }
}
