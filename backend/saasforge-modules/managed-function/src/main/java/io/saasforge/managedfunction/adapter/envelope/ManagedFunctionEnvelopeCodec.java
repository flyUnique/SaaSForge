package io.saasforge.managedfunction.adapter.envelope;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionPayloadValidator;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class ManagedFunctionEnvelopeCodec {

    private final ObjectMapper objectMapper;

    public ManagedFunctionEnvelopeCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null")
                .rebuild().findAndAddModules()
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    }

    public ManagedFunctionPayloadValidator payloadValidator() {
        return new ManagedFunctionPayloadValidator(objectMapper);
    }

    public Map<String, Object> encodeInvocation(
            String functionCode,
            String invocationCode,
            InvocationMode invocationMode,
            String jobId,
            String tenantId,
            String appId,
            String traceId,
            Instant issuedAt,
            Instant expiresAt,
            Map<String, Object> input,
            Writeback writeback
    ) {
        requireText(functionCode, "functionCode");
        requireText(invocationCode, "invocationCode");
        Objects.requireNonNull(invocationMode, "invocationMode must not be null");
        requireText(jobId, "jobId");
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(input, "input must not be null");
        if (invocationMode == InvocationMode.ASYNC && writeback == null) {
            throw new IllegalArgumentException("writeback is required for ASYNC invocations");
        }
        if (invocationMode == InvocationMode.SYNC && writeback != null) {
            throw new IllegalArgumentException("writeback must be omitted for SYNC invocations");
        }

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("schemaVersion", "v1");
        envelope.put("functionCode", functionCode);
        envelope.put("invocationCode", invocationCode);
        envelope.put("invocationMode", invocationMode.name());
        envelope.put("jobId", jobId);
        if (tenantId != null) {
            envelope.put("tenantId", tenantId);
        }
        if (appId != null) {
            envelope.put("appId", appId);
        }
        if (traceId != null) {
            envelope.put("traceId", traceId);
        }
        envelope.put("issuedAt", issuedAt.toString());
        envelope.put("expiresAt", expiresAt.toString());
        envelope.put("input", Map.copyOf(input));
        if (writeback != null) {
            Map<String, Object> writebackMap = new LinkedHashMap<>();
            writebackMap.put("baseUrl", writeback.baseUrl());
            writebackMap.put("token", writeback.token());
            writebackMap.put("expiresAt", writeback.expiresAt().toString());
            envelope.put("writeback", writebackMap);
        }
        return envelope;
    }

    public byte[] encodeInvocationBytes(
            String functionCode,
            String invocationCode,
            InvocationMode invocationMode,
            String jobId,
            String tenantId,
            String appId,
            String traceId,
            Instant issuedAt,
            Instant expiresAt,
            Map<String, Object> input,
            Writeback writeback
    ) {
        try {
            return objectMapper.writeValueAsBytes(encodeInvocation(
                    functionCode,
                    invocationCode,
                    invocationMode,
                    jobId,
                    tenantId,
                    appId,
                    traceId,
                    issuedAt,
                    expiresAt,
                    input,
                    writeback
            ));
        } catch (Exception ex) {
            throw new IllegalStateException("failed to encode managed function invocation envelope", ex);
        }
    }

    public ManagedFunctionInvokeResult decodeResult(byte[] body) {
        Objects.requireNonNull(body, "body must not be null");
        try {
            return decodeResult(objectMapper.readTree(body));
        } catch (Exception ex) {
            throw new IllegalArgumentException("failed to decode managed function result envelope", ex);
        }
    }

    public ManagedFunctionInvokeResult decodeResult(JsonNode node) {
        Objects.requireNonNull(node, "node must not be null");
        if (!"v1".equals(text(node, "schemaVersion"))) {
            throw new IllegalArgumentException("unsupported managed function result schemaVersion");
        }
        ExecutionStatus status = ExecutionStatus.valueOf(text(node, "executionStatus"));
        String runtimeRequestId = optionalText(node, "runtimeRequestId");
        return switch (status) {
            case COMPLETED -> {
                JsonNode outputNode = node.get("output");
                if (outputNode == null || outputNode.isNull() || !outputNode.isObject()) {
                    throw new IllegalArgumentException("output is required for COMPLETED results");
                }
                Map<String, Object> output = objectMapper.convertValue(outputNode, new TypeReference<>() {
                });
                yield ManagedFunctionInvokeResult.completed(output, runtimeRequestId);
            }
            case FAILED -> {
                JsonNode errorNode = node.get("error");
                if (errorNode == null || errorNode.isNull() || !errorNode.isObject()) {
                    throw new IllegalArgumentException("error is required for FAILED results");
                }
                yield ManagedFunctionInvokeResult.failed(
                        new ManagedFunctionInvokeResult.ManagedFunctionError(
                                text(errorNode, "code"),
                                text(errorNode, "message"),
                                errorNode.path("retryable").asBoolean(false)
                        ),
                        runtimeRequestId
                );
            }
            case ACCEPTED -> ManagedFunctionInvokeResult.accepted(runtimeRequestId);
        };
    }

    public Map<String, Object> encodeResult(
            String functionCode,
            String invocationCode,
            ManagedFunctionInvokeResult result
    ) {
        requireText(functionCode, "functionCode");
        requireText(invocationCode, "invocationCode");
        Objects.requireNonNull(result, "result must not be null");
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("schemaVersion", "v1");
        envelope.put("functionCode", functionCode);
        envelope.put("invocationCode", invocationCode);
        envelope.put("executionStatus", result.executionStatus().name());
        envelope.put("runtimeRequestId", result.runtimeRequestId());
        envelope.put("output", result.output());
        if (result.error() == null) {
            envelope.put("error", null);
        } else {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", result.error().code());
            error.put("message", result.error().message());
            error.put("retryable", result.error().retryable());
            envelope.put("error", error);
        }
        return envelope;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.asText();
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " must be a non-blank string when present");
        }
        return value.asText();
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    public record Writeback(String baseUrl, String token, Instant expiresAt) {
        public Writeback {
            requireText(baseUrl, "baseUrl");
            requireText(token, "token");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        }
    }
}
