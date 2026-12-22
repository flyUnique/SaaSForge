package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;

import java.time.Duration;
import java.time.Instant;

public record ManagedFunctionSessionCommand(
        ManagedFunctionTargetSnapshot target,
        String bindingDigest,
        String providerSessionId,
        Long operationId,
        String idempotencyKey,
        String requestDigest,
        Instant deadline,
        long generation,
        long fencingToken,
        Instant desiredExpiresAt,
        Duration idleTimeout,
        String workspaceBinding,
        ManagedFunctionSessionAuthority authority
) {

    public ManagedFunctionSessionCommand(ManagedFunctionTargetSnapshot target, String bindingDigest, String providerSessionId,
            Long operationId, String idempotencyKey, String requestDigest, Instant deadline, long generation,
            long fencingToken, Instant desiredExpiresAt, Duration idleTimeout, String workspaceBinding) {
        this(target, bindingDigest, providerSessionId, operationId, idempotencyKey, requestDigest, deadline,
                generation, fencingToken, desiredExpiresAt, idleTimeout, workspaceBinding, null);
    }

    public ManagedFunctionSessionCommand {
        if (target == null) {
            throw new IllegalArgumentException("target is required");
        }
        bindingDigest = required(bindingDigest, "bindingDigest");
        providerSessionId = sessionId(providerSessionId);
        if (operationId == null || operationId <= 0) {
            throw new IllegalArgumentException("operationId must be positive");
        }
        idempotencyKey = required(idempotencyKey, "idempotencyKey");
        requestDigest = required(requestDigest, "requestDigest");
        if (deadline == null) {
            throw new IllegalArgumentException("deadline is required");
        }
        if (generation <= 0 || fencingToken <= 0) {
            throw new IllegalArgumentException("generation and fencingToken must be positive");
        }
        if (desiredExpiresAt == null) {
            throw new IllegalArgumentException("desiredExpiresAt is required");
        }
        if (idleTimeout == null || idleTimeout.isZero() || idleTimeout.isNegative()) {
            throw new IllegalArgumentException("idleTimeout must be positive");
        }
        workspaceBinding = required(workspaceBinding, "workspaceBinding");
    }

    private static String sessionId(String value) {
        value = required(value, "providerSessionId");
        if (value.length() > 256 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("providerSessionId is invalid");
        }
        return value;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " is required and must not be padded");
        }
        return value;
    }

    @Override
    public String toString() {
        return "ManagedFunctionSessionCommand[target=" + target.code()
                + ", providerSessionId=[REDACTED], operationId=" + operationId
                + ", generation=" + generation + ", fencingToken=" + fencingToken + "]";
    }
}
