package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;

import java.time.Instant;
import java.util.Objects;

public record SandboxProviderOperationCompletion(
        SandboxRuntimeScope scope,
        String providerCode,
        String providerBindingDigest,
        Long sandboxId,
        Long operationId,
        SandboxOperationType operationType,
        String canonicalRequestDigest,
        long fencingToken,
        SandboxProviderOperationResult result,
        Instant receivedAt,
        boolean replacesProviderInstance
) {

    public SandboxProviderOperationCompletion {
        Objects.requireNonNull(scope, "scope must not be null");
        providerCode = requireText(providerCode, "providerCode");
        providerBindingDigest = requireDigest(providerBindingDigest, "providerBindingDigest");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        operationId = requirePositive(operationId, "operationId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        canonicalRequestDigest = requireDigest(canonicalRequestDigest, "canonicalRequestDigest");
        if (fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
        Objects.requireNonNull(result, "result must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
    }

    public SandboxProviderOperationCompletion withFencingToken(long nextFencingToken) {
        return new SandboxProviderOperationCompletion(
                scope,
                providerCode,
                providerBindingDigest,
                sandboxId,
                operationId,
                operationType,
                canonicalRequestDigest,
                nextFencingToken,
                result,
                receivedAt,
                replacesProviderInstance
        );
    }

    public SandboxProviderOperationCompletion asReplacementRestore() {
        return new SandboxProviderOperationCompletion(
                scope,
                providerCode,
                providerBindingDigest,
                sandboxId,
                operationId,
                operationType,
                canonicalRequestDigest,
                fencingToken,
                result,
                receivedAt,
                true
        );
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
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }
}
