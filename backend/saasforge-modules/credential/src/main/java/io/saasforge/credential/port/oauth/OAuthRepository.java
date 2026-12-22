package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;

import java.util.List;
import java.util.Optional;

/** Scoped protocol storage; locking and every write require a real application transaction. */
public interface OAuthRepository {
    Optional<OAuthClientRegistration> registration(CredentialScope scope, Long credentialId, boolean lock);
    Optional<OAuthClientRegistration> registrationById(CredentialScope scope,Long registrationId,boolean lock);
    List<OAuthClientRegistration> registrationsUsingTlsBindings(CredentialScope scope, List<Long> bindingIds);
    void insertRegistration(OAuthClientRegistration registration);
    boolean updateRegistration(OAuthClientRegistration registration, long expectedVersion);
    Optional<OAuthConnection> connection(CredentialScope scope, Long id, boolean lock);
    List<OAuthConnection> connections(CredentialScope scope, Long credentialId);
    void insertConnection(OAuthConnection connection);
    boolean updateConnection(OAuthConnection connection, long expectedVersion);
    Optional<OAuthRefreshGrant> grant(CredentialScope scope, Long connectionId, boolean lock);
    void insertGrant(OAuthRefreshGrant grant);
    boolean updateGrant(OAuthRefreshGrant grant, long expectedVersion);
    Optional<OAuthTokenSet> token(CredentialScope scope, String cacheKey, boolean lock);
    List<OAuthTokenSet> tokens(CredentialScope scope, Long credentialId);
    Optional<OAuthTokenSet> usableSeed(io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey key, java.time.Instant at);
    boolean hasUsableConnectionToken(io.saasforge.credential.core.model.CredentialRecord root, OAuthConnection connection, java.time.Instant at);
    List<OAuthTokenSet> availableTokensPage(CredentialScope scope, Long credentialId, Long connectionId, Long bindingId, long afterId, int limit);
    default Iterable<OAuthTokenSet> availableTokens(CredentialScope scope, Long credentialId, Long connectionId, Long bindingId) {
        return io.saasforge.credential.core.support.CredentialBatches.scan(
                (after, limit) -> availableTokensPage(scope, credentialId, connectionId, bindingId, after, limit), OAuthTokenSet::id);
    }
    void insertToken(OAuthTokenSet token);
    boolean updateToken(OAuthTokenSet token, long expectedTokenVersion);
    Optional<OAuthTokenOperation> operation(CredentialScope scope, Long id, boolean lock);
    List<OAuthTokenOperation> operations(CredentialScope scope, Long credentialId);
    record AcquisitionHistory(long maximumGeneration, long recentAttempts, boolean configurationFailure) { }
    AcquisitionHistory acquisitionHistory(CredentialScope scope, Long credentialId, String cacheKey, java.time.Instant since);
    Optional<OAuthTokenOperation> activeOperation(CredentialScope scope, Long credentialId, String cacheKey, Long refreshGrantId);
    List<OAuthTokenOperation> activeOperationsPage(CredentialScope scope, Long credentialId, Long connectionId, long afterId, int limit);
    default Iterable<OAuthTokenOperation> activeOperations(CredentialScope scope, Long credentialId, Long connectionId) {
        return io.saasforge.credential.core.support.CredentialBatches.scan(
                (after, limit) -> activeOperationsPage(scope, credentialId, connectionId, after, limit), OAuthTokenOperation::id);
    }
    default boolean hasActiveOperation(CredentialScope scope, Long credentialId, Long connectionId) {
        return !activeOperationsPage(scope, credentialId, connectionId, 0, 1).isEmpty();
    }
    void insertOperation(OAuthTokenOperation operation);
    boolean updateOperation(OAuthTokenOperation operation, long expectedVersion);
}
