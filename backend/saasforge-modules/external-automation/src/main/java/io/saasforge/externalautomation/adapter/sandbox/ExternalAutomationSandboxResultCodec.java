package io.saasforge.externalautomation.adapter.sandbox;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public final class ExternalAutomationSandboxResultCodec {

    private static final String RESULT_SCHEMA_VERSION = "v1";
    private static final Set<String> ROOT_FIELDS = Set.of("schemaVersion", "result");
    private static final Set<String> RESULT_FIELDS = Set.of(
            "outcome",
            "summary",
            "site_code",
            "operation_code",
            "operation_version",
            "schema_version",
            "data",
            "artifacts",
            "warnings",
            "checkpoint",
            "message"
    );

    private final ObjectMapper objectMapper;

    public ExternalAutomationSandboxResultCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public ExternalAutomationExecutionResult decode(String resultText, int maxBytes) {
        if (resultText == null || resultText.isBlank()) {
            throw invalidResult("missing result output");
        }
        if (maxBytes < 1) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        if (resultText.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new IllegalStateException("sandbox external automation result is too large");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(resultText);
        } catch (JacksonException exception) {
            throw invalidResult("malformed json", exception);
        }
        requireObject(root, "root");
        requireOnlyFields(root, ROOT_FIELDS, "root");
        if (!RESULT_SCHEMA_VERSION.equals(text(root.get("schemaVersion"), "schemaVersion"))) {
            throw invalidResult("unsupported schema version");
        }
        JsonNode result = root.get("result");
        requireObject(result, "result");
        requireOnlyFields(result, RESULT_FIELDS, "result");
        try {
            return objectMapper.convertValue(result, ExternalAutomationExecutionResult.class);
        } catch (IllegalArgumentException exception) {
            throw invalidResult("invalid result", exception);
        }
    }

    private static void requireObject(JsonNode node, String name) {
        if (node == null || !node.isObject()) {
            throw invalidResult(name + " must be an object");
        }
    }

    private static void requireOnlyFields(JsonNode node, Set<String> allowedFields, String name) {
        Set<String> unexpectedFields = new HashSet<>();
        node.propertyNames().iterator().forEachRemaining(field -> {
            if (!allowedFields.contains(field)) {
                unexpectedFields.add(field);
            }
        });
        if (!unexpectedFields.isEmpty()) {
            throw invalidResult(name + " contains unexpected fields: " + unexpectedFields);
        }
    }

    private static String text(JsonNode node, String name) {
        if (node == null || !node.isTextual() || node.textValue().isBlank()) {
            throw invalidResult(name + " must be text");
        }
        return node.textValue();
    }

    private static IllegalStateException invalidResult(String reason) {
        return new IllegalStateException("sandbox external automation result is invalid: " + reason);
    }

    private static IllegalStateException invalidResult(String reason, Throwable cause) {
        return new IllegalStateException("sandbox external automation result is invalid: " + reason, cause);
    }
}
