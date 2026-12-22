package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record SandboxProviderEventEnvelope(
        SandboxRuntimeScope scope,
        String providerCode,
        String providerBindingDigest,
        Long sandboxId,
        Optional<Long> processId,
        String capabilityNonceDigest,
        long sequence,
        String providerEventId,
        String canonicalEventDigest,
        Long operationId,
        SandboxOperationType operationType,
        String canonicalRequestDigest,
        Optional<String> leaseId,
        long fencingToken,
        Instant receivedAt
) {

    public SandboxProviderEventEnvelope {
        Objects.requireNonNull(scope, "scope must not be null");
        providerCode = requireText(providerCode, "providerCode");
        providerBindingDigest = requireDigest(providerBindingDigest, "providerBindingDigest");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        processId = processId == null ? Optional.empty() : processId.map(value -> requirePositive(value, "processId"));
        capabilityNonceDigest = requireDigest(capabilityNonceDigest, "capabilityNonceDigest");
        if (sequence <= 0) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        providerEventId = requireText(providerEventId, "providerEventId");
        canonicalEventDigest = requireDigest(canonicalEventDigest, "canonicalEventDigest");
        operationId = requirePositive(operationId, "operationId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        canonicalRequestDigest = requireDigest(canonicalRequestDigest, "canonicalRequestDigest");
        leaseId = leaseId == null ? Optional.empty() : leaseId.map(value -> requireText(value, "leaseId"));
        if (fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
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

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
