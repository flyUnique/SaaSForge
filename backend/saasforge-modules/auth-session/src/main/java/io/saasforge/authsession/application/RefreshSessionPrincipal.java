package io.saasforge.authsession.application;

import io.saasforge.security.PrincipalType;

import java.util.Objects;

public record RefreshSessionPrincipal(
        Long tenantId,
        Long appId,
        PrincipalType principalType,
        Long principalId,
        String clientCode,
        io.saasforge.authsession.domain.SessionAuthenticationOrigin origin
) {
    public RefreshSessionPrincipal {
        Objects.requireNonNull(origin, "origin must not be null");
        clientCode = io.saasforge.authsession.domain.RefreshSession.normalizeClientCode(clientCode);
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(principalType, "principalType must not be null");
        if (tenantId <= 0 || appId <= 0 || principalId == null || principalId <= 0
                || (principalType != PrincipalType.SYS_USER && principalType != PrincipalType.CUSTOMER)) {
            throw new IllegalArgumentException("refresh session requires a registered interactive identity and positive scope IDs");
        }
    }
}
