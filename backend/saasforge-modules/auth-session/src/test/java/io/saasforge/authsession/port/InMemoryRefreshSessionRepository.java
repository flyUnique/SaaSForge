package io.saasforge.authsession.port;

import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.RefreshTokenStatus;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

public class InMemoryRefreshSessionRepository implements RefreshSessionRepository {

    private final AtomicLong ids = new AtomicLong(1000L);
    private final Map<Long, RefreshSession> sessions = new LinkedHashMap<>();
    private final Map<Long, RefreshToken> tokens = new LinkedHashMap<>();

    @Override
    public RefreshSession saveSession(RefreshSession session) {
        RefreshSession saved = session.id() == null ? session.withId(ids.incrementAndGet()) : session;
        sessions.put(saved.id(), saved);
        return saved;
    }

    @Override
    public RefreshToken saveToken(RefreshToken token) {
        RefreshToken saved = token.id() == null ? token.withId(ids.incrementAndGet()) : token;
        tokens.put(saved.id(), saved);
        return saved;
    }

    @Override
    public Optional<RefreshTokenBundle> findByTokenHashForUpdate(String tokenHash) {
        return tokens.values().stream()
                .filter(token -> token.tokenHash().equals(tokenHash))
                .findFirst()
                .map(token -> new RefreshTokenBundle(sessions.get(token.sessionId()), token));
    }

    @Override
    public Optional<RefreshTokenBundle> findActiveTokenBySessionIdForUpdate(Long sessionId) {
        return tokens.values().stream()
                .filter(token -> Objects.equals(token.sessionId(), sessionId))
                .filter(token -> token.status() == RefreshTokenStatus.ACTIVE)
                .reduce((first, second) -> second)
                .map(token -> new RefreshTokenBundle(sessions.get(token.sessionId()), token));
    }

    @Override
    public Optional<RefreshSession> findSession(Long sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    @Override
    public void updateSession(RefreshSession session) {
        sessions.put(session.id(), session);
    }

    @Override
    public void updateToken(RefreshToken token) {
        tokens.put(token.id(), token);
    }

    @Override
    public void revokeSessionTokens(Long sessionId, Instant now) {
        tokens.replaceAll((id, token) -> Objects.equals(token.sessionId(), sessionId) ? token.revoke(now) : token);
    }

    @Override
    public int revokeExternalIdentityGlobally(String sourceCode, Long identityId, long version, Instant now, String reference) {
        var ids = sessions.values().stream().filter(session -> session.origin().external()
                && session.origin().sourceCode().equals(sourceCode) && session.origin().externalIdentityId().equals(identityId)
                && session.origin().authenticationVersion() < version && session.status() == RefreshSessionStatus.ACTIVE)
                .map(RefreshSession::id).toList();
        for (var id : ids) { sessions.put(id, sessions.get(id).revoke(now, reference)); revokeSessionTokens(id, now); }
        return ids.size();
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
        List<Long> matchedSessionIds = sessions.values().stream()
                .filter(session -> Objects.equals(session.tenantId(), tenantId))
                .filter(session -> session.principalType() == principalType)
                .filter(session -> Objects.equals(session.principalId(), principalId))
                .filter(session -> session.clientType() == clientType)
                .filter(session -> session.clientCode().equals(clientCode))
                .filter(session -> session.status() == RefreshSessionStatus.ACTIVE)
                .map(RefreshSession::id)
                .toList();
        matchedSessionIds.forEach(sessionId -> {
            sessions.computeIfPresent(sessionId, (ignored, session) -> session.revoke(now, reason));
            revokeSessionTokens(sessionId, now);
        });
        return matchedSessionIds.size();
    }

    public RefreshSession session(Long sessionId) {
        return sessions.get(sessionId);
    }

    public RefreshToken activeToken(Long sessionId) {
        return tokens.values().stream()
                .filter(token -> Objects.equals(token.sessionId(), sessionId))
                .reduce((first, second) -> second)
                .orElseThrow();
    }

    public RefreshToken tokenByPlaintext(String plaintext) {
        return tokens.values().stream()
                .filter(token -> token.tokenHash().equals("hash:" + plaintext))
                .findFirst()
                .orElseThrow();
    }
}
