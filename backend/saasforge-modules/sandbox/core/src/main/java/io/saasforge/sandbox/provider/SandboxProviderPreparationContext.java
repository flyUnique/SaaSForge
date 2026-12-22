package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Objects;

public record SandboxProviderPreparationContext(
        SandboxRuntimeScope scope,
        Long sandboxId,
        Long operationId,
        String providerRouteDigest,
        String idempotencyKey,
        Instant issuedAt,
        Instant deadline,
        String providerRouteSnapshot
) {

    public SandboxProviderPreparationContext(SandboxRuntimeScope scope, Long sandboxId, Long operationId,
            String providerRouteDigest, String idempotencyKey, Instant issuedAt, Instant deadline) {
        this(scope, sandboxId, operationId, providerRouteDigest, idempotencyKey, issuedAt, deadline, "{}");
    }

    public SandboxProviderPreparationContext {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(providerRouteSnapshot, "providerRouteSnapshot must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        operationId = requirePositive(operationId, "operationId");
        providerRouteDigest = requireDigest(providerRouteDigest, "providerRouteDigest");
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        if (!deadline.isAfter(issuedAt)) {
            throw new IllegalArgumentException("deadline must be after issuedAt");
        }
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
