package io.saasforge.app.auth.token;

import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record AccessTokenClaims(
        Long appId,
        String appCode,
        Long tenantId,
        PrincipalType principalType,
        Long principalId,
        Long sessionId,
        Instant issuedAt,
        Instant expiresAt
) {
    public AccessTokenClaims {
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(appCode, "appCode must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(principalType, "principalType must not be null");
        Objects.requireNonNull(principalId, "principalId must not be null");
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }
}
