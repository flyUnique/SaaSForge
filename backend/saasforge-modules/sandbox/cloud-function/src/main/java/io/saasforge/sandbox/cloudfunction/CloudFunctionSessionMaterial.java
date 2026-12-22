package io.saasforge.sandbox.cloudfunction;

import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;

public record CloudFunctionSessionMaterial(
        String providerSessionId,
        ManagedFunctionPlatform platform,
        String targetCode,
        String targetBindingDigest,
        ManagedFunctionSessionRoutingType affinityRoutingType,
        String affinityKeyName,
        String affinityValue,
        String workspaceBinding,
        long generation,
        long fencingToken,
        Instant providerCreatedAt,
        Instant providerHardExpiresAt,
        Instant providerIdleExpiresAt,
        String providerState,
        String runtimeInstanceId,
        String physicalSessionBinding,
        String bindingDigest,
        Long tenantId,
        Long sourceAppId,
        Long logicalSandboxId
) {

    public CloudFunctionSessionMaterial {
        providerSessionId = text(providerSessionId, "providerSessionId");
        if (platform == null || platform == ManagedFunctionPlatform.GENERIC
                || platform == ManagedFunctionPlatform.HUAWEI_FUNCTIONGRAPH) {
            throw new IllegalArgumentException("platform must support native function sessions");
        }
        targetCode = text(targetCode, "targetCode");
        targetBindingDigest = text(targetBindingDigest, "targetBindingDigest");
        if (affinityRoutingType == null || affinityRoutingType == ManagedFunctionSessionRoutingType.NONE) {
            throw new IllegalArgumentException("affinityRoutingType must route a session");
        }
        affinityKeyName = text(affinityKeyName, "affinityKeyName");
        affinityValue = text(affinityValue, "affinityValue");
        workspaceBinding = text(workspaceBinding, "workspaceBinding");
        if (generation <= 0 || fencingToken <= 0) {
            throw new IllegalArgumentException("generation and fencingToken must be positive");
        }
        if (providerCreatedAt == null || providerHardExpiresAt == null || providerIdleExpiresAt == null
                || !providerHardExpiresAt.isAfter(providerCreatedAt)
                || !providerIdleExpiresAt.isAfter(providerCreatedAt)) {
            throw new IllegalArgumentException("provider timestamps are invalid");
        }
        providerState = text(providerState, "providerState");
        runtimeInstanceId = text(runtimeInstanceId, "runtimeInstanceId");
        physicalSessionBinding = digest(physicalSessionBinding, "physicalSessionBinding");
        bindingDigest = digest(bindingDigest, "bindingDigest");
        tenantId = positive(tenantId, "tenantId");
        sourceAppId = positive(sourceAppId, "sourceAppId");
        logicalSandboxId = positive(logicalSandboxId, "logicalSandboxId");
    }

    public void requireBinding(
            String expectedBindingDigest,
            SandboxRuntimeScope scope,
            Long sandboxId,
            long currentFencingToken
    ) {
        if (!bindingDigest.equals(expectedBindingDigest)
                || !tenantId.equals(scope.tenantId())
                || !sourceAppId.equals(scope.sourceAppId())
                || !logicalSandboxId.equals(sandboxId)
                || fencingToken > currentFencingToken) {
            throw new SandboxLeaseLostException("cloud-function session material does not match the trusted binding");
        }
    }

    @Override
    public String toString() {
        return "CloudFunctionSessionMaterial[providerSessionId=[REDACTED], platform=" + platform
                + ", targetCode=" + targetCode + ", targetBindingDigest=" + targetBindingDigest
                + ", affinityRoutingType=" + affinityRoutingType + ", affinityKeyName=" + affinityKeyName
                + ", affinityValue=[REDACTED]"
                + ", workspaceBinding=[REDACTED], generation=" + generation + ", fencingToken=" + fencingToken
                + ", providerCreatedAt=" + providerCreatedAt + ", providerHardExpiresAt=" + providerHardExpiresAt
                + ", providerIdleExpiresAt=" + providerIdleExpiresAt + ", providerState=" + providerState
                + ", runtimeInstanceId=[REDACTED], physicalSessionBinding=[REDACTED], bindingDigest=" + bindingDigest
                + ", tenantId=" + tenantId + ", sourceAppId=" + sourceAppId
                + ", logicalSandboxId=" + logicalSandboxId + ']';
    }

    private static String text(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(name + " is invalid");
        }
        return value;
    }

    private static String digest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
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
