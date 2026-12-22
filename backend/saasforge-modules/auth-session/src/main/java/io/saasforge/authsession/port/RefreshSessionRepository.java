package io.saasforge.authsession.port;

import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Optional;

public interface RefreshSessionRepository {

    RefreshSession saveSession(RefreshSession session);

    RefreshToken saveToken(RefreshToken token);

    Optional<RefreshTokenBundle> findByTokenHashForUpdate(String tokenHash);

    Optional<RefreshTokenBundle> findActiveTokenBySessionIdForUpdate(Long sessionId);

    Optional<RefreshSession> findSession(Long sessionId);

    void updateSession(RefreshSession session);

    void updateToken(RefreshToken token);

    void revokeSessionTokens(Long sessionId, Instant now);

    /** Explicit GLOBAL reference revocation; native and newer authority generations are excluded. */
    int revokeExternalIdentityGlobally(String sourceCode, Long identityId, long beforeAuthenticationVersion,
            Instant now, String executionReference);

    int revokeByPrincipal(
            Long tenantId,
            PrincipalType principalType,
            Long principalId,
            RefreshClientType clientType,
            String clientCode,
            Instant now,
            String reason
    );
}
