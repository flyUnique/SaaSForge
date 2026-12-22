package io.saasforge.authsession.adapter.persistence.mybatis;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.RefreshTokenStatus;
import io.saasforge.security.PrincipalType;

final class AuthRefreshSessionEntityConverter {

    private AuthRefreshSessionEntityConverter() {
    }

    static AuthRefreshSessionEntity toSessionEntity(RefreshSession session) {
        AuthRefreshSessionEntity entity = new AuthRefreshSessionEntity();
        entity.setId(session.id());
        entity.setAuthenticationOrigin(session.origin().type().name());
        entity.setOriginSourceCode(session.origin().sourceCode());
        entity.setExternalIdentityId(session.origin().externalIdentityId());
        entity.setAuthenticationVersion(session.origin().authenticationVersion());
        entity.setTenantId(session.tenantId());
        entity.setAppId(session.appId());
        entity.setPrincipalType(session.principalType().name());
        entity.setPrincipalId(session.principalId());
        entity.setClientType(session.clientType().name());
        entity.setClientCode(session.clientCode());
        entity.setStatus(session.status().name());
        entity.setAbsoluteExpiresAt(session.absoluteExpiresAt());
        entity.setIdleExpiresAt(session.idleExpiresAt());
        entity.setLastRefreshedAt(session.lastRefreshedAt());
        entity.setLastUsedAt(session.lastUsedAt());
        entity.setRevokedAt(session.revokedAt());
        entity.setRevokeReason(session.revokeReason());
        entity.setCreatedAt(session.createdAt());
        entity.setUpdatedAt(session.updatedAt());
        entity.setVersionNo(session.versionNo());
        return entity;
    }

    static RefreshSession toSessionDomain(AuthRefreshSessionEntity entity) {
        return new RefreshSession(
                entity.getId(),
                entity.getTenantId(),
                entity.getAppId(),
                PrincipalType.valueOf(entity.getPrincipalType()),
                entity.getPrincipalId(),
                RefreshClientType.valueOf(entity.getClientType()),
                entity.getClientCode(),
                RefreshSessionStatus.valueOf(entity.getStatus()),
                entity.getAbsoluteExpiresAt(),
                entity.getIdleExpiresAt(),
                entity.getLastRefreshedAt(),
                entity.getLastUsedAt(),
                entity.getRevokedAt(),
                entity.getRevokeReason(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(), new io.saasforge.authsession.domain.SessionAuthenticationOrigin(
                        io.saasforge.authsession.domain.SessionAuthenticationOrigin.Type.valueOf(entity.getAuthenticationOrigin()),
                        entity.getOriginSourceCode(), entity.getExternalIdentityId(), entity.getAuthenticationVersion())
        );
    }

    static AuthRefreshTokenEntity toTokenEntity(RefreshToken token) {
        AuthRefreshTokenEntity entity = new AuthRefreshTokenEntity();
        entity.setId(token.id());
        entity.setSessionId(token.sessionId());
        entity.setTokenHash(token.tokenHash());
        entity.setStatus(token.status().name());
        entity.setRotationNo(token.rotationNo());
        entity.setIssuedAt(token.issuedAt());
        entity.setExpiresAt(token.expiresAt());
        entity.setUsedAt(token.usedAt());
        entity.setReplacedByTokenId(token.replacedByTokenId());
        entity.setCreatedAt(token.createdAt());
        entity.setUpdatedAt(token.updatedAt());
        entity.setVersionNo(token.versionNo());
        return entity;
    }

    static RefreshToken toTokenDomain(AuthRefreshTokenEntity entity) {
        return new RefreshToken(
                entity.getId(),
                entity.getSessionId(),
                entity.getTokenHash(),
                RefreshTokenStatus.valueOf(entity.getStatus()),
                entity.getRotationNo(),
                entity.getIssuedAt(),
                entity.getExpiresAt(),
                entity.getUsedAt(),
                entity.getReplacedByTokenId(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo()
        );
    }
}
