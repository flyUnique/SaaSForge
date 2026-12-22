package io.saasforge.sandbox.core.metadata;


import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

public record SandboxProviderRoute(
        Long id,
        SandboxMetadataScope scope,
        String code,
        Integer version,
        SandboxMetadataScope templateScope,
        String templateCode,
        Integer templateVersion,
        String templateDigest,
        String providerCode,
        String protocolVersion,
        String digest,
        String routeSnapshot,
        boolean enabled,
        Instant publishedAt
) {

    public SandboxProviderRoute {
        requirePositive(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        requireText(code, "code");
        if (version == null || version <= 0) {
            throw new IllegalArgumentException("version must be positive");
        }
        Objects.requireNonNull(templateScope, "templateScope must not be null");
        requireText(templateCode, "templateCode");
        if (templateVersion == null || templateVersion <= 0) {
            throw new IllegalArgumentException("templateVersion must be positive");
        }
        requireDigest(templateDigest, "templateDigest");
        requireVisibleTemplateScope(scope, templateScope);
        requireText(providerCode, "providerCode");
        requireText(protocolVersion, "protocolVersion");
        requireDigest(digest, "digest");
        routeSnapshot = requireText(routeSnapshot, "routeSnapshot");
        Objects.requireNonNull(publishedAt, "publishedAt must not be null");
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static void requireDigest(String value, String name) {
        requireText(value, name);
        if (!value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
    }

    private static void requireVisibleTemplateScope(
            SandboxMetadataScope routeScope,
            SandboxMetadataScope templateScope
    ) {
        if (routeScope.type() == MetadataScope.GLOBAL
                && templateScope.type() != MetadataScope.GLOBAL) {
            throw new IllegalArgumentException("GLOBAL route must bind a GLOBAL template");
        }
        if (routeScope instanceof SandboxAppMetadataScope routeApp
                && templateScope instanceof SandboxAppMetadataScope templateApp
                && !routeApp.appId().equals(templateApp.appId())) {
            throw new IllegalArgumentException("APP route must bind a template from the same app");
        }
    }
}
