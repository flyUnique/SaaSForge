package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.metadata.SandboxTemplateSpec;
import io.saasforge.metadata.MetadataScope;

import java.util.Objects;

public record SandboxProviderRouteValidationContext(
        MetadataScope routeScope,
        Long sourceAppId,
        MetadataScope templateScope,
        Long templateAppId,
        String templateCode,
        int templateVersion,
        String templateDigest,
        SandboxTemplateSpec templateSpec
) {

    public SandboxProviderRouteValidationContext {
        Objects.requireNonNull(routeScope, "routeScope must not be null");
        sourceAppId = requirePositive(sourceAppId, "sourceAppId");
        Objects.requireNonNull(templateScope, "templateScope must not be null");
        if (templateScope == MetadataScope.GLOBAL) {
            if (templateAppId != null) {
                throw new IllegalArgumentException("GLOBAL templateAppId must be null");
            }
        } else {
            templateAppId = requirePositive(templateAppId, "templateAppId");
            if (!templateAppId.equals(sourceAppId)) {
                throw new IllegalArgumentException("APP template must belong to sourceAppId");
            }
        }
        templateCode = requireText(templateCode, "templateCode");
        if (templateVersion <= 0) {
            throw new IllegalArgumentException("templateVersion must be positive");
        }
        if (templateDigest == null || !templateDigest.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("templateDigest must be a sha256 digest");
        }
        Objects.requireNonNull(templateSpec, "templateSpec must not be null");
        if (routeScope == MetadataScope.GLOBAL && templateScope != MetadataScope.GLOBAL) {
            throw new IllegalArgumentException("GLOBAL route requires a GLOBAL template");
        }
    }

    private static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
