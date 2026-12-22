package io.saasforge.authsession.application;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.RefreshTokenStatus;
import io.saasforge.authsession.port.RefreshSessionRepository;
import io.saasforge.authsession.port.RefreshTokenBundle;
import io.saasforge.authsession.port.RefreshTokenGenerator;
import io.saasforge.authsession.port.RefreshTokenHasher;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public class RefreshSessionService {

    private static final Logger log = LoggerFactory.getLogger(RefreshSessionService.class);

    private final RefreshSessionRepository repository;
    private final RefreshTokenGenerator tokenGenerator;
    private final RefreshTokenHasher tokenHasher;
    private final Clock clock;
    private final RefreshSessionTtlPolicy ttlPolicy;
    private final io.saasforge.authsession.port.ExternalSessionAuthority externalAuthority;

    public RefreshSessionService(
            RefreshSessionRepository repository,
            RefreshTokenGenerator tokenGenerator,
            RefreshTokenHasher tokenHasher,
            Clock clock,
            RefreshSessionTtlPolicy ttlPolicy,
            io.saasforge.authsession.port.ExternalSessionAuthority externalAuthority
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.tokenGenerator = Objects.requireNonNull(tokenGenerator, "tokenGenerator must not be null");
        this.tokenHasher = Objects.requireNonNull(tokenHasher, "tokenHasher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.externalAuthority = Objects.requireNonNull(externalAuthority);
        this.ttlPolicy = Objects.requireNonNull(ttlPolicy, "ttlPolicy must not be null");
    }

    @Transactional(noRollbackFor = RefreshSessionException.class)
    public IssuedRefreshSession create(CreateRefreshSessionCommand command) {
        externalAuthority.requireForCreation(new RefreshSessionPrincipal(command.context().tenantId(), command.context().appId(),
                command.context().actor().actorType(), command.context().actor().actorId(), command.clientCode(), command.origin()), command.context().appContext());
        Instant now = clock.instant();
        Instant idleExpiresAt = now.plus(ttlPolicy.idleTtl(command.clientType()));
        Instant absoluteExpiresAt = now.plus(ttlPolicy.absoluteTtl());
        RefreshSession session = repository.saveSession(RefreshSession.create(
                command.context(),
                command.clientType(),
                command.clientCode(),
                now,
                idleExpiresAt,
                absoluteExpiresAt, command.origin()
        ));
        String plaintext = tokenGenerator.generate();
        RefreshToken token = repository.saveToken(RefreshToken.issue(
                session.id(),
                tokenHasher.hash(plaintext),
                1L,
                now,
                idleExpiresAt
        ));
        log.info(
                "refreshSessionCreated tenantId={} sessionId={} principalType={} principalId={} clientType={} clientCode={} expiresAt={} traceId={}",
                command.context().tenantId(),
                session.id(),
                command.context().actor().actorType(),
                command.context().actor().actorId(),
                command.clientType(),
                command.clientCode(),
                token.expiresAt(),
                command.context().traceId()
        );
        return new IssuedRefreshSession(session.id(), plaintext, token.expiresAt(), command.context());
    }

    @Transactional(noRollbackFor = RefreshSessionException.class)
    public IssuedRefreshSession refresh(RefreshAccessTokenCommand command) {
        Instant now = clock.instant();
        RefreshTokenBundle bundle = repository.findByTokenHashForUpdate(tokenHasher.hash(command.refreshToken()))
                .orElseThrow(() -> failure(RefreshSessionFailure.INVALID, "refresh token invalid"));
        ensureClientType(bundle.session(), command.clientType());
        ensureClientCode(bundle.session(), command.clientCode());
        if (bundle.token().status() != RefreshTokenStatus.ACTIVE) {
            markTokenReused(bundle, now);
            throw failure(RefreshSessionFailure.REUSED, "refresh token reused");
        }

        SecurityContext context = command.contextResolver().apply(bundle.session().principal());
        ensureApp(bundle.session(), context.appId());
        externalAuthority.requireCurrentContext(bundle.session().principal(), context);
        IssuedRefreshSession issued = rotateActiveToken(bundle, context, command.clientType(), now);
        log.info(
                "refreshSessionRefreshed tenantId={} sessionId={} principalType={} principalId={} clientType={} clientCode={} expiresAt={} traceId={}",
                context.tenantId(),
                bundle.session().id(),
                bundle.session().principal().principalType(),
                bundle.session().principal().principalId(),
                command.clientType(),
                command.clientCode(),
                issued.refreshTokenExpiresAt(),
                context.traceId()
        );
        return issued;
    }

    @Transactional(noRollbackFor = RefreshSessionException.class)
    public IssuedRefreshSession rotateSession(
            Long sessionId,
            SecurityContext context,
            RefreshClientType clientType,
            String clientCode
    ) {
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(clientType, "clientType must not be null");
        clientCode = RefreshSession.normalizeClientCode(clientCode);
        Instant now = clock.instant();
        RefreshTokenBundle bundle = repository.findActiveTokenBySessionIdForUpdate(sessionId)
                .orElseThrow(() -> failure(RefreshSessionFailure.INVALID, "refresh session active token not found"));
        ensureClientType(bundle.session(), clientType);
        ensureClientCode(bundle.session(), clientCode);
        ensureApp(bundle.session(), context.appId());
        externalAuthority.requireCurrentContext(bundle.session().principal(), context);
        IssuedRefreshSession issued = rotateActiveToken(bundle, context, bundle.session().clientType(), now);
        log.info(
                "refreshSessionRotated tenantId={} sessionId={} principalType={} principalId={} clientType={} clientCode={} expiresAt={} traceId={}",
                context.tenantId(),
                bundle.session().id(),
                bundle.session().principal().principalType(),
                bundle.session().principal().principalId(),
                clientType,
                bundle.session().clientCode(),
                issued.refreshTokenExpiresAt(),
                context.traceId()
        );
        return issued;
    }

    private IssuedRefreshSession rotateActiveToken(
            RefreshTokenBundle bundle,
            SecurityContext context,
            RefreshClientType clientType,
            Instant now
    ) {
        if (!bundle.session().isUsableAt(now) || !bundle.token().isUsableAt(now)) {
            expireSession(bundle.session(), now);
            throw failure(RefreshSessionFailure.EXPIRED, "refresh session expired");
        }

        Instant nextIdleExpiresAt = boundedIdleExpiry(bundle.session(), clientType, now);
        String plaintext = tokenGenerator.generate();
        RefreshToken replacement = repository.saveToken(RefreshToken.issue(
                bundle.session().id(),
                tokenHasher.hash(plaintext),
                bundle.token().rotationNo() + 1,
                now,
                nextIdleExpiresAt
        ));
        repository.updateToken(bundle.token().rotate(now, replacement.id()));
        repository.updateSession(bundle.session().bindContext(context, now, nextIdleExpiresAt));
        return new IssuedRefreshSession(bundle.session().id(), plaintext, replacement.expiresAt(), context);
    }

    @Transactional(noRollbackFor = RefreshSessionException.class)
    public void revokeByRefreshToken(
            String refreshToken,
            RefreshClientType clientType,
            String clientCode,
            String reason
    ) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        Objects.requireNonNull(clientType, "clientType must not be null");
        String normalizedClientCode = RefreshSession.normalizeClientCode(clientCode);
        Instant now = clock.instant();
        repository.findByTokenHashForUpdate(tokenHasher.hash(refreshToken))
                .ifPresent(bundle -> {
                    ensureClientType(bundle.session(), clientType);
                    ensureClientCode(bundle.session(), normalizedClientCode);
                    repository.updateSession(bundle.session().revoke(now, reason));
                    repository.revokeSessionTokens(bundle.session().id(), now);
                    log.info(
                            "refreshSessionRevoked sessionId={} principalType={} principalId={} clientType={} clientCode={} reason={}",
                            bundle.session().id(),
                            bundle.session().principal().principalType(),
                            bundle.session().principal().principalId(),
                            bundle.session().clientType(),
                            bundle.session().clientCode(),
                            reason
                    );
                });
    }

    @Transactional(noRollbackFor = RefreshSessionException.class)
    public int revokeByPrincipal(
            Long tenantId,
            PrincipalType principalType,
            Long principalId,
            RefreshClientType clientType,
            String clientCode,
            String reason
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(principalType, "principalType must not be null");
        Objects.requireNonNull(principalId, "principalId must not be null");
        Objects.requireNonNull(clientType, "clientType must not be null");
        clientCode = RefreshSession.normalizeClientCode(clientCode);
        int revoked = repository.revokeByPrincipal(
                tenantId,
                principalType,
                principalId,
                clientType,
                clientCode,
                clock.instant(),
                reason
        );
        log.info(
                "refreshSessionsRevokedByPrincipal tenantId={} principalType={} principalId={} clientType={} clientCode={} revokedCount={} reason={}",
                tenantId,
                principalType,
                principalId,
                clientType,
                clientCode,
                revoked,
                reason
        );
        return revoked;
    }

    @Transactional
    public int revokeExternalIdentityGlobally(String sourceCode, Long identityId, long authenticationVersion, String executionReference) {
        if (executionReference == null || !executionReference.startsWith("event:") || executionReference.length() > 200) {
            throw new IllegalArgumentException("External revocation requires the actual event execution reference");
        }
        return repository.revokeExternalIdentityGlobally(sourceCode, identityId, authenticationVersion, clock.instant(), executionReference);
    }

    public RefreshSession requireActiveSession(Long sessionId) {
        RefreshSession session = repository.findSession(sessionId)
                .orElseThrow(() -> failure(RefreshSessionFailure.INVALID, "refresh session not found"));
        if (session.status() == RefreshSessionStatus.REVOKED) {
            throw failure(RefreshSessionFailure.REVOKED, "refresh session revoked");
        }
        if (!session.isUsableAt(clock.instant())) {
            throw failure(RefreshSessionFailure.EXPIRED, "refresh session expired");
        }
        return session;
    }

    public void requireAuthorityForCreation(RefreshSessionPrincipal principal, io.saasforge.security.AppContext app) {
        externalAuthority.requireForCreation(principal, app);
    }

    public void requireCurrentAuthority(RefreshSession session, io.saasforge.security.AppContext app) {
        externalAuthority.requireCurrent(session.principal(), app);
    }

    public void requireCurrentContextAuthority(RefreshSession session, SecurityContext current) {
        externalAuthority.requireCurrentContext(session.principal(), current);
    }

    private void ensureClientType(RefreshSession session, RefreshClientType clientType) {
        if (session.clientType() != clientType) {
            throw failure(RefreshSessionFailure.INVALID, "refresh token client type mismatch");
        }
    }

    private void ensureClientCode(RefreshSession session, String clientCode) {
        if (!session.clientCode().equals(clientCode)) {
            throw failure(RefreshSessionFailure.INVALID, "refresh token client code mismatch");
        }
    }

    private void ensureApp(RefreshSession session, Long appId) {
        if (!session.appId().equals(appId)) {
            throw failure(RefreshSessionFailure.INVALID, "refresh token app mismatch");
        }
    }

    private void markTokenReused(RefreshTokenBundle bundle, Instant now) {
        repository.updateToken(bundle.token().reuse(now));
        repository.updateSession(bundle.session().revoke(now, "REFRESH_TOKEN_REUSED"));
        repository.revokeSessionTokens(bundle.session().id(), now);
        log.warn(
                "refreshTokenReuseDetected sessionId={} principalType={} principalId={} clientType={} clientCode={}",
                bundle.session().id(),
                bundle.session().principal().principalType(),
                bundle.session().principal().principalId(),
                bundle.session().clientType(),
                bundle.session().clientCode()
        );
    }

    private void expireSession(RefreshSession session, Instant now) {
        repository.updateSession(session.expire(now));
        repository.revokeSessionTokens(session.id(), now);
        log.info(
                "refreshSessionExpired sessionId={} principalType={} principalId={} clientType={} clientCode={}",
                session.id(),
                session.principal().principalType(),
                session.principal().principalId(),
                session.clientType(),
                session.clientCode()
        );
    }

    private Instant boundedIdleExpiry(RefreshSession session, RefreshClientType clientType, Instant now) {
        Instant nextIdleExpiresAt = now.plus(ttlPolicy.idleTtl(clientType));
        return nextIdleExpiresAt.isAfter(session.absoluteExpiresAt())
                ? session.absoluteExpiresAt()
                : nextIdleExpiresAt;
    }

    private RefreshSessionException failure(RefreshSessionFailure failure, String message) {
        return new RefreshSessionException(failure, message);
    }
}
