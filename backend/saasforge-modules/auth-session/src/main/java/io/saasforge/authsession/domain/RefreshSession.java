package io.saasforge.authsession.domain;

import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public record RefreshSession(
        Long id,
        Long tenantId,
        Long appId,
        PrincipalType principalType,
        Long principalId,
        RefreshClientType clientType,
        String clientCode,
        RefreshSessionStatus status,
        Instant absoluteExpiresAt,
        Instant idleExpiresAt,
        Instant lastRefreshedAt,
        Instant lastUsedAt,
        Instant revokedAt,
        String revokeReason,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo,
        SessionAuthenticationOrigin origin
) {
    public RefreshSession {
        Objects.requireNonNull(origin, "authentication origin is required");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(principalType, "principalType must not be null");
        Objects.requireNonNull(principalId, "principalId must not be null");
        Objects.requireNonNull(clientType, "clientType must not be null");
        clientCode = normalizeClientCode(clientCode);
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(absoluteExpiresAt, "absoluteExpiresAt must not be null");
        Objects.requireNonNull(idleExpiresAt, "idleExpiresAt must not be null");
        Objects.requireNonNull(lastRefreshedAt, "lastRefreshedAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        versionNo = versionNo == null ? 0L : versionNo;
    }

    public static RefreshSession create(
            SecurityContext context,
            RefreshClientType clientType,
            String clientCode,
            Instant now,
            Instant idleExpiresAt,
            Instant absoluteExpiresAt,
            SessionAuthenticationOrigin origin
    ) {
        Objects.requireNonNull(context, "context must not be null");
        return new RefreshSession(
                null,
                context.tenantId(),
                context.appId(),
                context.actor().actorType(),
                context.actor().actorId(),
                clientType,
                clientCode,
                RefreshSessionStatus.ACTIVE,
                absoluteExpiresAt,
                idleExpiresAt,
                now,
                null,
                null,
                null,
                now,
                now,
                0L, origin
        );
    }

    public RefreshSession withId(Long id) {
        return new RefreshSession(
                id,
                tenantId,
                appId,
                principalType,
                principalId,
                clientType,
                clientCode,
                status,
                absoluteExpiresAt,
                idleExpiresAt,
                lastRefreshedAt,
                lastUsedAt,
                revokedAt,
                revokeReason,
                createdAt,
                updatedAt,
                versionNo, origin
        );
    }

    public RefreshSessionPrincipal principal() {
        return new RefreshSessionPrincipal(tenantId, appId, principalType, principalId, clientCode, origin);
    }

    public boolean isUsableAt(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return status == RefreshSessionStatus.ACTIVE
                && idleExpiresAt.isAfter(now)
                && absoluteExpiresAt.isAfter(now);
    }

    public RefreshSession refresh(Instant now, Instant nextIdleExpiresAt) {
        return bindContext(tenantId, appId, principalType, principalId, now, nextIdleExpiresAt);
    }

    public RefreshSession bindContext(SecurityContext context, Instant now, Instant nextIdleExpiresAt) {
        Objects.requireNonNull(context, "context must not be null");
        return bindContext(
                context.tenantId(),
                context.appId(),
                context.actor().actorType(),
                context.actor().actorId(),
                now,
                nextIdleExpiresAt
        );
    }

    private RefreshSession bindContext(
            Long nextTenantId,
            Long nextAppId,
            PrincipalType nextPrincipalType,
            Long nextPrincipalId,
            Instant now,
            Instant nextIdleExpiresAt
    ) {
        if (!appId.equals(nextAppId) || principalType != nextPrincipalType || !principalId.equals(nextPrincipalId)) {
            throw new IllegalArgumentException("Session App and registered subject are immutable");
        }
        Instant boundedIdleExpiresAt = nextIdleExpiresAt.isAfter(absoluteExpiresAt)
                ? absoluteExpiresAt
                : nextIdleExpiresAt;
        return new RefreshSession(
                id,
                nextTenantId,
                nextAppId,
                nextPrincipalType,
                nextPrincipalId,
                clientType,
                clientCode,
                status,
                absoluteExpiresAt,
                boundedIdleExpiresAt,
                now,
                now,
                revokedAt,
                revokeReason,
                createdAt,
                now,
                versionNo + 1, origin
        );
    }

    public RefreshSession revoke(Instant now, String reason) {
        return new RefreshSession(
                id,
                tenantId,
                appId,
                principalType,
                principalId,
                clientType,
                clientCode,
                RefreshSessionStatus.REVOKED,
                absoluteExpiresAt,
                idleExpiresAt,
                lastRefreshedAt,
                lastUsedAt,
                now,
                reason,
                createdAt,
                now,
                versionNo + 1, origin
        );
    }

    public RefreshSession expire(Instant now) {
        return new RefreshSession(
                id,
                tenantId,
                appId,
                principalType,
                principalId,
                clientType,
                clientCode,
                RefreshSessionStatus.EXPIRED,
                absoluteExpiresAt,
                idleExpiresAt,
                lastRefreshedAt,
                lastUsedAt,
                revokedAt,
                revokeReason,
                createdAt,
                now,
                versionNo + 1, origin
        );
    }

    public static String normalizeClientCode(String clientCode) {
        if (clientCode == null || clientCode.isBlank()) {
            throw new IllegalArgumentException("clientCode must not be blank");
        }
        return clientCode.trim();
    }
}
