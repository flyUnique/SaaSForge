package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import io.saasforge.common.json.LongValueContract;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record SandboxAsyncJobSubmission(
        SandboxRuntimeScope scope,
        Long sandboxId,
        Long operationId,
        SandboxOperationType operationType,
        String idempotencyKey,
        Map<String, Object> payload
) {

    public static final String JOB_TYPE = "sandbox.operation.delivery";
    public static final String BIZ_TYPE = "sandbox_operation";

    public SandboxAsyncJobSubmission {
        Objects.requireNonNull(scope, "scope must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        operationId = requirePositive(operationId, "operationId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        Long payloadOperationId = parseOnlyOperationId(payload);
        if (!operationId.equals(payloadOperationId)) {
            throw new IllegalArgumentException("payload operationId must match submission operationId");
        }
        payload = Boolean.TRUE.equals(payload.get("reconcile")) ? reconciliationPayloadFor(operationId) : payloadFor(operationId);
    }

    public static Map<String, Object> payloadFor(Long operationId) {
        return Map.of("operationId", requirePositive(operationId, "operationId").toString());
    }

    public static Map<String, Object> reconciliationPayloadFor(Long operationId) {
        return Map.of("operationId", requirePositive(operationId, "operationId").toString(), "reconcile", true);
    }

    public static Long parseOnlyOperationId(Map<String, Object> payload) {
        Map<String, Object> requiredPayload = Objects.requireNonNull(payload, "payload must not be null");
        if (!requiredPayload.keySet().equals(Set.of("operationId"))
                && !(requiredPayload.keySet().equals(Set.of("operationId", "reconcile"))
                && Boolean.TRUE.equals(requiredPayload.get("reconcile")))) {
            throw new IllegalArgumentException("payload must contain operationId and optionally reconcile=true");
        }
        return LongValueContract.positiveString(requiredPayload.get("operationId"), "operationId");
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
