package io.saasforge.credential.testsupport;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.port.oauth.OAuthAttemptRepository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Sequential behavior double; session-quota races are tested against PostgreSQL. */
public final class MemoryOAuthAttemptRepository implements OAuthAttemptRepository {
    private final Map<Long,OAuthAuthorizationAttempt> values = new LinkedHashMap<>();
    @Override public Optional<OAuthAuthorizationAttempt> find(CredentialScope scope,Long id,boolean lock) { return Optional.ofNullable(values.get(id)).filter(v -> v.scope().equals(scope)); }
    @Override public Optional<OAuthAuthorizationAttempt> findPublicCallbackCandidate(Long registrationId,String stateDigest) {
        return values.values().stream().filter(v -> v.registrationId().equals(registrationId) && v.proofs().stateHash().equals(stateDigest)).findFirst();
    }
    @Override public Optional<OAuthAuthorizationAttempt> findPublicCompletionCandidate(Long id) { return Optional.ofNullable(values.get(id)); }
    @Override public void lockInitiatingSession(CredentialScope scope,Long sessionId) { }
    @Override public List<OAuthAuthorizationAttempt> outstandingForSession(CredentialScope scope,Long sessionId,Instant at) {
        return values.values().stream().filter(v -> v.scope().equals(scope) && v.sessionId().equals(sessionId) && !v.terminal() && v.expiresAt().isAfter(at)).toList();
    }
    @Override public List<OAuthAuthorizationAttempt> forCredential(CredentialScope scope,Long credentialId) {
        return values.values().stream().filter(v -> v.scope().equals(scope) && v.credentialId().equals(credentialId)).toList();
    }
    @Override public List<OAuthAuthorizationAttempt> activePage(CredentialScope scope, Long credentialId, Long connectionId, long after, int limit) {
        io.saasforge.credential.core.support.CredentialBatches.limit(limit);
        return values.values().stream().filter(v -> v.scope().equals(scope) && v.credentialId().equals(credentialId)
                && !v.terminal() && v.id() > after && (connectionId == null || connectionId.equals(v.connectionId())))
                .sorted(java.util.Comparator.comparing(OAuthAuthorizationAttempt::id)).limit(limit).toList();
    }
    @Override public void insert(OAuthAuthorizationAttempt value) { values.put(value.id(),value); }
    @Override public boolean update(OAuthAuthorizationAttempt value,long expectedVersion) {
        if (find(value.scope(),value.id(),false).filter(v -> v.versionNo() == expectedVersion).isEmpty()) return false;
        values.put(value.id(),value); return true;
    }
}
