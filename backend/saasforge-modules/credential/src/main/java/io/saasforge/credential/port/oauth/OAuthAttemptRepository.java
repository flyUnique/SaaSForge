package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OAuthAttemptRepository {
    Optional<OAuthAuthorizationAttempt> find(CredentialScope scope, Long id, boolean lock);
    /** Public capability lookup: only a verified high-entropy state digest may recover the stored scope. */
    Optional<OAuthAuthorizationAttempt> findPublicCallbackCandidate(Long registrationId, String stateDigest);
    /** An ID grants no authority; both browser proofs and the actual original session are still required. */
    Optional<OAuthAuthorizationAttempt> findPublicCompletionCandidate(Long id);
    void lockInitiatingSession(CredentialScope scope, Long sessionId);
    List<OAuthAuthorizationAttempt> outstandingForSession(CredentialScope scope, Long sessionId, Instant at);
    List<OAuthAuthorizationAttempt> forCredential(CredentialScope scope, Long credentialId);
    List<OAuthAuthorizationAttempt> activePage(CredentialScope scope, Long credentialId, Long connectionId, long afterId, int limit);
    default Iterable<OAuthAuthorizationAttempt> activeForCredential(CredentialScope scope, Long credentialId, Long connectionId) {
        return io.saasforge.credential.core.support.CredentialBatches.scan(
                (after, limit) -> activePage(scope, credentialId, connectionId, after, limit), OAuthAuthorizationAttempt::id);
    }
    void insert(OAuthAuthorizationAttempt attempt);
    boolean update(OAuthAuthorizationAttempt attempt, long expectedVersion);
}
