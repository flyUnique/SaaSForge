package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record SandboxProviderRequestContext(
        SandboxRuntimeScope scope,
        SandboxProviderOperationIdentity operationIdentity,
        String templateDigest,
        String profileDigest,
        SandboxPreparedProviderBinding preparedBinding,
        SandboxProviderEffectRecorder effectRecorder,
        Optional<SandboxProviderSessionMaterial> sessionMaterial,
        Optional<SandboxTraceParent> traceParent,
        String leaseId,
        Long fencingToken,
        Instant issuedAt,
        Instant deadline,
        SandboxProviderJobProof jobProof
) {

    public SandboxProviderRequestContext(SandboxRuntimeScope scope, SandboxProviderOperationIdentity operationIdentity,
            String templateDigest, String profileDigest, SandboxPreparedProviderBinding preparedBinding,
            SandboxProviderEffectRecorder effectRecorder, Optional<SandboxProviderSessionMaterial> sessionMaterial,
            Optional<SandboxTraceParent> traceParent, String leaseId, Long fencingToken, Instant issuedAt, Instant deadline) {
        this(scope, operationIdentity, templateDigest, profileDigest, preparedBinding, effectRecorder, sessionMaterial,
                traceParent, leaseId, fencingToken, issuedAt, deadline, null);
    }

    public SandboxProviderRequestContext {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(operationIdentity, "operationIdentity must not be null");
        templateDigest = requireDigest(templateDigest, "templateDigest");
        profileDigest = requireDigest(profileDigest, "profileDigest");
        Objects.requireNonNull(preparedBinding, "preparedBinding must not be null");
        Objects.requireNonNull(effectRecorder, "effectRecorder must not be null");
        sessionMaterial = sessionMaterial == null ? Optional.empty() : sessionMaterial;
        traceParent = traceParent == null ? Optional.empty() : traceParent;
        if (leaseId == null || leaseId.isBlank()) {
            throw new IllegalArgumentException("leaseId must not be blank");
        }
        if (fencingToken == null || fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        if (!deadline.isAfter(issuedAt)) {
            throw new IllegalArgumentException("deadline must be after issuedAt");
        }
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
