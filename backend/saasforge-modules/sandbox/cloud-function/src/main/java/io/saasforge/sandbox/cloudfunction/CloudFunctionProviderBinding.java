package io.saasforge.sandbox.cloudfunction;

import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;

import java.util.Objects;

public record CloudFunctionProviderBinding(
        ManagedFunctionRouteBinding managedFunction,
        String providerRouteDigest,
        String runtimeCredentialReference,
        String workspaceBinding,
        String providerScopeTag,
        Long tenantId,
        Long sourceAppId,
        Long logicalSandboxId
) {

    public CloudFunctionProviderBinding {
        Objects.requireNonNull(managedFunction, "managedFunction must not be null");
        providerRouteDigest = digest(providerRouteDigest, "providerRouteDigest");
        runtimeCredentialReference = identifier(runtimeCredentialReference, "runtimeCredentialReference");
        workspaceBinding = identifier(workspaceBinding, "workspaceBinding");
        providerScopeTag = identifier(providerScopeTag, "providerScopeTag");
        tenantId = positive(tenantId, "tenantId");
        sourceAppId = positive(sourceAppId, "sourceAppId");
        logicalSandboxId = positive(logicalSandboxId, "logicalSandboxId");
    }

    private static String digest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }

    private static String identifier(String value, String name) {
        if (value == null || !value.matches("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$")) {
            throw new IllegalArgumentException(name + " is invalid");
        }
        return value;
    }

    private static Long positive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
