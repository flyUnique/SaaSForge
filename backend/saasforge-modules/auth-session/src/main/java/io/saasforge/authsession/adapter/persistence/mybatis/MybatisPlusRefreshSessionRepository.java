package io.saasforge.authsession.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.RefreshTokenStatus;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.port.RefreshSessionRepository;
import io.saasforge.authsession.port.RefreshTokenBundle;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusRefreshSessionRepository implements RefreshSessionRepository {

    private final AuthRefreshSessionMapper sessionMapper;
    private final AuthRefreshTokenMapper tokenMapper;

    public MybatisPlusRefreshSessionRepository(
            AuthRefreshSessionMapper sessionMapper,
            AuthRefreshTokenMapper tokenMapper
    ) {
        this.sessionMapper = Objects.requireNonNull(sessionMapper, "sessionMapper must not be null");
        this.tokenMapper = Objects.requireNonNull(tokenMapper, "tokenMapper must not be null");
    }

    @Override
    public RefreshSession saveSession(RefreshSession session) {
        AuthRefreshSessionEntity entity = AuthRefreshSessionEntityConverter.toSessionEntity(session);
        sessionMapper.insert(entity);
        return AuthRefreshSessionEntityConverter.toSessionDomain(entity);
    }

    @Override
    public RefreshToken saveToken(RefreshToken token) {
        AuthRefreshTokenEntity entity = AuthRefreshSessionEntityConverter.toTokenEntity(token);
        tokenMapper.insert(entity);
        return AuthRefreshSessionEntityConverter.toTokenDomain(entity);
    }

    @Override
    public Optional<RefreshTokenBundle> findByTokenHashForUpdate(String tokenHash) {
        // Resolve the immutable parent without locking the child. Every write locks session first.
        var candidate = tokenMapper.selectOne(Wrappers.lambdaQuery(AuthRefreshTokenEntity.class)
                .eq(AuthRefreshTokenEntity::getTokenHash, tokenHash));
        if (candidate == null) return Optional.empty();
        var session = lockSession(candidate.getSessionId());
        if (session == null) return Optional.empty();
        var token = tokenMapper.selectOne(Wrappers.lambdaQuery(AuthRefreshTokenEntity.class)
                .eq(AuthRefreshTokenEntity::getId, candidate.getId())
                .eq(AuthRefreshTokenEntity::getSessionId, session.getId())
                .eq(AuthRefreshTokenEntity::getTokenHash, tokenHash).last("FOR UPDATE"));
        if (token == null) return Optional.empty();
        return Optional.of(new RefreshTokenBundle(AuthRefreshSessionEntityConverter.toSessionDomain(session),
                AuthRefreshSessionEntityConverter.toTokenDomain(token)));
    }

    @Override
    public Optional<RefreshTokenBundle> findActiveTokenBySessionIdForUpdate(Long sessionId) {
        var session = lockSession(sessionId);
        if (session == null) return Optional.empty();
        var token = tokenMapper.selectList(Wrappers.lambdaQuery(AuthRefreshTokenEntity.class)
                .eq(AuthRefreshTokenEntity::getSessionId, sessionId)
                .eq(AuthRefreshTokenEntity::getStatus, RefreshTokenStatus.ACTIVE.name())
                .orderByDesc(AuthRefreshTokenEntity::getRotationNo).last("LIMIT 1 FOR UPDATE"))
                .stream().findFirst().orElse(null);
        if (token == null) return Optional.empty();
        return Optional.of(new RefreshTokenBundle(AuthRefreshSessionEntityConverter.toSessionDomain(session),
                AuthRefreshSessionEntityConverter.toTokenDomain(token)));
    }

    private AuthRefreshSessionEntity lockSession(Long sessionId) {
        return sessionMapper.selectOne(Wrappers.lambdaQuery(AuthRefreshSessionEntity.class)
                .eq(AuthRefreshSessionEntity::getId, sessionId).last("FOR UPDATE"));
    }

    @Override
    public Optional<RefreshSession> findSession(Long sessionId) {
        return Optional.ofNullable(sessionMapper.selectById(sessionId))
                .map(AuthRefreshSessionEntityConverter::toSessionDomain);
    }

    @Override
    public void updateSession(RefreshSession session) {
        MybatisPlusRepositorySupport.upsertById(
                sessionMapper,
                AuthRefreshSessionEntityConverter.toSessionEntity(session)
        );
    }

    @Override
    public void updateToken(RefreshToken token) {
        MybatisPlusRepositorySupport.upsertById(tokenMapper, AuthRefreshSessionEntityConverter.toTokenEntity(token));
    }

    @Override
    public void revokeSessionTokens(Long sessionId, Instant now) {
        tokenMapper.selectList(Wrappers.lambdaQuery(AuthRefreshTokenEntity.class)
                        .eq(AuthRefreshTokenEntity::getSessionId, sessionId))
                .stream()
                .map(AuthRefreshSessionEntityConverter::toTokenDomain)
                .filter(token -> token.status() == RefreshTokenStatus.ACTIVE
                        || token.status() == RefreshTokenStatus.ROTATED)
                .map(token -> token.revoke(now))
                .map(AuthRefreshSessionEntityConverter::toTokenEntity)
                .forEach(tokenMapper::updateById);
    }

    @Override
    public int revokeExternalIdentityGlobally(String sourceCode, Long identityId, long beforeAuthenticationVersion,
            Instant now, String executionReference) {
        if (sourceCode == null || !sourceCode.matches("[a-z][a-z0-9-]*") || identityId == null || identityId <= 0
                || beforeAuthenticationVersion < 0 || executionReference == null || executionReference.isBlank()) {
            throw new IllegalArgumentException("Explicit external identity revocation authority required");
        }
        var sessions = sessionMapper.selectList(Wrappers.lambdaQuery(AuthRefreshSessionEntity.class)
                .eq(AuthRefreshSessionEntity::getAuthenticationOrigin, "EXTERNAL_IDENTITY")
                .eq(AuthRefreshSessionEntity::getOriginSourceCode, sourceCode).eq(AuthRefreshSessionEntity::getExternalIdentityId, identityId)
                .lt(AuthRefreshSessionEntity::getAuthenticationVersion, beforeAuthenticationVersion)
                .eq(AuthRefreshSessionEntity::getStatus, RefreshSessionStatus.ACTIVE.name())
                .orderByAsc(AuthRefreshSessionEntity::getId).last("FOR UPDATE"));
        for (var row : sessions) {
            var session = AuthRefreshSessionEntityConverter.toSessionDomain(row);
            updateSession(session.revoke(now, executionReference));
            revokeSessionTokens(session.id(), now);
        }
        return sessions.size();
    }

    @Override
    public int revokeByPrincipal(
            Long tenantId,
            PrincipalType principalType,
            Long principalId,
            RefreshClientType clientType,
            String clientCode,
            Instant now,
            String reason
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(principalType, "principalType must not be null");
        Objects.requireNonNull(principalId, "principalId must not be null");
        Objects.requireNonNull(clientType, "clientType must not be null");
        clientCode = RefreshSession.normalizeClientCode(clientCode);
        Objects.requireNonNull(now, "now must not be null");
        String revokeReason = reason == null || reason.isBlank() ? null : reason.trim();
        var sessions = sessionMapper.selectList(Wrappers.lambdaQuery(AuthRefreshSessionEntity.class)
                .eq(AuthRefreshSessionEntity::getTenantId, tenantId)
                .eq(AuthRefreshSessionEntity::getPrincipalType, principalType.name())
                .eq(AuthRefreshSessionEntity::getPrincipalId, principalId)
                .eq(AuthRefreshSessionEntity::getClientType, clientType.name())
                .eq(AuthRefreshSessionEntity::getClientCode, clientCode)
                .eq(AuthRefreshSessionEntity::getStatus, RefreshSessionStatus.ACTIVE.name())
                .orderByAsc(AuthRefreshSessionEntity::getId).last("FOR UPDATE"));
        sessions.stream()
                .map(AuthRefreshSessionEntityConverter::toSessionDomain)
                .map(session -> session.revoke(now, revokeReason))
                .map(AuthRefreshSessionEntityConverter::toSessionEntity)
                .forEach(sessionMapper::updateById);
        sessions.forEach(session -> revokeSessionTokens(session.getId(), now));
        return sessions.size();
    }
}
