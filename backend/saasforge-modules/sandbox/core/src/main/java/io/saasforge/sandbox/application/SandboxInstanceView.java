package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record SandboxInstanceView(
        Long sandboxId,
        SandboxRuntimeScope scope,
        SandboxInstanceStatus status,
        String ownerType,
        String ownerRef,
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerCode,
        String protocolVersion,
        Optional<String> providerScopeTag,
        Optional<Instant> expiresAt,
        Instant createdAt,
        Instant updatedAt
) {

    public SandboxInstanceView {
        sandboxId = requirePositive(sandboxId, "sandboxId");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(status, "status must not be null");
        ownerType = requireText(ownerType, "ownerType");
        ownerRef = requireText(ownerRef, "ownerRef");
        templateCode = requireText(templateCode, "templateCode");
        requirePositiveVersion(templateVersion, "templateVersion");
        profileCode = requireText(profileCode, "profileCode");
        requirePositiveVersion(profileVersion, "profileVersion");
        providerCode = requireText(providerCode, "providerCode");
        protocolVersion = requireText(protocolVersion, "protocolVersion");
        providerScopeTag = providerScopeTag == null ? Optional.empty() : providerScopeTag;
        expiresAt = expiresAt == null ? Optional.empty() : expiresAt;
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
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

    private static void requirePositiveVersion(int version, String name) {
        if (version <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
