package io.saasforge.app.auth.token;

import java.util.Set;

public record TenantSelectionClaims(
        Long userId,
        Long appId,
        String appCode,
        String clientCode,
        Set<Long> allowedTenantIds,
        io.saasforge.authsession.domain.SessionAuthenticationOrigin origin,
        java.time.Instant externalCredentialExpiresAt
) {
    public TenantSelectionClaims {
        if (origin == null || origin.external() != (externalCredentialExpiresAt != null)) {
            throw new IllegalArgumentException("Selection authentication origin and credential deadline required");
        }
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("userId must not be null");
        }
        if (appId == null || appId <= 0) {
            throw new IllegalArgumentException("appId must not be null");
        }
        if (appCode == null || appCode.isBlank()) {
            throw new IllegalArgumentException("appCode must not be blank");
        }
        if (clientCode == null || clientCode.isBlank()) {
            throw new IllegalArgumentException("clientCode must not be blank");
        }
        if (allowedTenantIds == null || allowedTenantIds.isEmpty()) {
            throw new IllegalArgumentException("allowedTenantIds must not be empty");
        }
        if (allowedTenantIds.stream().anyMatch(tenantId -> tenantId == null || tenantId <= 0)) {
            throw new IllegalArgumentException("allowedTenantIds must not contain null");
        }
        appCode = appCode.trim();
        clientCode = clientCode.trim();
        allowedTenantIds = Set.copyOf(allowedTenantIds);
    }

    public boolean containsTenant(Long tenantId) {
        return tenantId != null && allowedTenantIds.contains(tenantId);
    }
}
