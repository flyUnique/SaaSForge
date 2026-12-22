package io.saasforge.sandbox.core.scope;

public record SandboxRuntimeScope(Long tenantId, Long sourceAppId) {

    public SandboxRuntimeScope {
        if (tenantId == null || tenantId <= 0 || sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("tenantId and sourceAppId must be positive");
        }
    }
}
