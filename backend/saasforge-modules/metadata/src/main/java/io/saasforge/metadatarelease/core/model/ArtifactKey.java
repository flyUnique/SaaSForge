package io.saasforge.metadatarelease.core.model;

public record ArtifactKey(
        String resourceType,
        String metadataScope,
        String appCode,
        String tenantCode,
        String resourceCode
) {
    public ArtifactKey {
        resourceType = ReleaseModelRules.required(resourceType, "resourceType");
        if (!resourceType.matches("[A-Z][A-Z0-9_]{0,127}")) {
            throw new IllegalArgumentException("invalid resourceType");
        }
        metadataScope = ReleaseModelRules.required(metadataScope, "metadataScope");
        if (!"APP".equals(metadataScope) && !"TENANT".equals(metadataScope) && !"GLOBAL".equals(metadataScope)) {
            throw new IllegalArgumentException("metadataScope must be APP, TENANT or GLOBAL");
        }
        if (!"GLOBAL".equals(metadataScope)) {
            appCode = ReleaseModelRules.identity(appCode, "appCode");
        } else if (appCode != null && !appCode.isBlank()) {
            throw new IllegalArgumentException("GLOBAL artifact appCode must be empty");
        } else {
            appCode = null;
        }
        if ("TENANT".equals(metadataScope)) {
            tenantCode = ReleaseModelRules.identity(tenantCode, "tenantCode");
        } else if (tenantCode != null && !tenantCode.isBlank()) {
            throw new IllegalArgumentException("APP and GLOBAL artifact tenantCode must be empty");
        } else {
            tenantCode = null;
        }
        resourceCode = ReleaseModelRules.identity(resourceCode, "resourceCode");
    }
}
