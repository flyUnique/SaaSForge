package io.saasforge.security;

public record AuthorizationRequest(
        String permissionCode,
        String resourceCode,
        DataScopeType requiredScope,
        Long resourceTenantId
) {
    public AuthorizationRequest(String permissionCode, String resourceCode) {
        this(permissionCode, resourceCode, null, null);
    }

    public AuthorizationRequest(String permissionCode, String resourceCode, Long resourceTenantId) {
        this(permissionCode, resourceCode, null, resourceTenantId);
    }

    public AuthorizationRequest(String permissionCode, String resourceCode, DataScopeType requiredScope) {
        this(permissionCode, resourceCode, requiredScope, null);
    }

    public AuthorizationRequest {
        if (permissionCode == null || permissionCode.isBlank()) {
            throw new IllegalArgumentException("permissionCode must not be blank");
        }
        if (resourceCode == null || resourceCode.isBlank()) {
            throw new IllegalArgumentException("resourceCode must not be blank");
        }
    }
}
