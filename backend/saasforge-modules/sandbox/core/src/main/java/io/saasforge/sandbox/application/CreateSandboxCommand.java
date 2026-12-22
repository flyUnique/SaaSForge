package io.saasforge.sandbox.application;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.saasforge.sandbox.core.scope.SandboxResourceScopes;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Objects;

public record CreateSandboxCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        String ownerType,
        String ownerRef,
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerRouteCode,
        int providerRouteVersion,
        String idempotencyKey,
        SandboxResourceScopes resourceScopes,
        @JsonInclude(JsonInclude.Include.NON_NULL) String archiveExecutionDigest,
        @JsonInclude(JsonInclude.Include.NON_NULL) String inlineInputDigest
) {

    /** Existing callers keep their APP-first resolution contract. */
    public CreateSandboxCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        String ownerType,
        String ownerRef,
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerRouteCode,
        int providerRouteVersion,
        String idempotencyKey
    ) {
        this(scope, actor, ownerType, ownerRef, templateCode, templateVersion, profileCode, profileVersion, providerRouteCode, providerRouteVersion, idempotencyKey, null);
    }

    public CreateSandboxCommand(SandboxRuntimeScope scope, SandboxActorRef actor, String ownerType, String ownerRef,
            String templateCode, int templateVersion, String profileCode, int profileVersion, String providerRouteCode,
            int providerRouteVersion, String idempotencyKey, SandboxResourceScopes resourceScopes) {
        this(scope, actor, ownerType, ownerRef, templateCode, templateVersion, profileCode, profileVersion,
                providerRouteCode, providerRouteVersion, idempotencyKey, resourceScopes, null);
    }

    public CreateSandboxCommand(SandboxRuntimeScope scope, SandboxActorRef actor, String ownerType, String ownerRef,
            String templateCode, int templateVersion, String profileCode, int profileVersion, String providerRouteCode,
            int providerRouteVersion, String idempotencyKey, SandboxResourceScopes resourceScopes, String archiveExecutionDigest) {
        this(scope, actor, ownerType, ownerRef, templateCode, templateVersion, profileCode, profileVersion,
                providerRouteCode, providerRouteVersion, idempotencyKey, resourceScopes, archiveExecutionDigest, null);
    }

    public CreateSandboxCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        ownerType = requireText(ownerType, "ownerType");
        ownerRef = requireText(ownerRef, "ownerRef");
        templateCode = requireText(templateCode, "templateCode");
        requirePositiveVersion(templateVersion, "templateVersion");
        profileCode = requireText(profileCode, "profileCode");
        requirePositiveVersion(profileVersion, "profileVersion");
        providerRouteCode = requireText(providerRouteCode, "providerRouteCode");
        requirePositiveVersion(providerRouteVersion, "providerRouteVersion");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        if (archiveExecutionDigest != null && !archiveExecutionDigest.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("archive execution digest is invalid");
        }
        if (inlineInputDigest != null && !inlineInputDigest.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("inline input digest is invalid");
        }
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
