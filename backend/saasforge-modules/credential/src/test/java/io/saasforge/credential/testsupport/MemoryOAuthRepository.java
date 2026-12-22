package io.saasforge.credential.testsupport;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;
import io.saasforge.credential.port.oauth.OAuthRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class MemoryOAuthRepository implements OAuthRepository {
    public boolean rejectHistoricalReads;
    private final Map<Long, OAuthClientRegistration> registrations = new LinkedHashMap<>();
    private final Map<Long, OAuthConnection> connections = new LinkedHashMap<>();
    private final Map<Long, OAuthRefreshGrant> grants = new LinkedHashMap<>();
    private final Map<Long, OAuthTokenSet> tokens = new LinkedHashMap<>();
    private final Map<Long, OAuthTokenOperation> operations = new LinkedHashMap<>();
    @Override public Optional<OAuthClientRegistration> registration(CredentialScope scope, Long credentialId, boolean lock) {
        return registrations.values().stream().filter(v -> v.scope().equals(scope) && v.credentialId().equals(credentialId)).findFirst();
    }
    @Override public Optional<OAuthClientRegistration> registrationById(CredentialScope scope,Long id,boolean lock) {return Optional.ofNullable(registrations.get(id)).filter(r->r.scope().equals(scope));}
    @Override public List<OAuthClientRegistration> registrationsUsingTlsBindings(CredentialScope scope,List<Long> ids) {
        return registrations.values().stream().filter(r -> r.scope().equals(scope) && ids.contains(r.configuration().tokenPolicy().tlsBindingId())).toList();
    }
    @Override public void insertRegistration(OAuthClientRegistration value) { registrations.put(value.id(), value); }
    @Override public boolean updateRegistration(OAuthClientRegistration value, long expected) {
        if (registration(value.scope(), value.credentialId(), false).filter(v -> v.versionNo() == expected).isEmpty()) return false;
        registrations.put(value.id(), value); return true;
    }
    @Override public Optional<OAuthConnection> connection(CredentialScope scope, Long id, boolean lock) {
        return Optional.ofNullable(connections.get(id)).filter(v -> v.scope().equals(scope));
    }
    @Override public List<OAuthConnection> connections(CredentialScope scope, Long credentialId) {
        return connections.values().stream().filter(v -> v.scope().equals(scope) && v.credentialId().equals(credentialId)).toList();
    }
    @Override public void insertConnection(OAuthConnection value) { connections.put(value.id(), value); }
    @Override public boolean updateConnection(OAuthConnection value, long expected) {
        if (connection(value.scope(), value.id(), false).filter(v -> v.versionNo() == expected).isEmpty()) return false;
        connections.put(value.id(), value); return true;
    }
    @Override public Optional<OAuthRefreshGrant> grant(CredentialScope scope, Long connectionId, boolean lock) {
        return grants.values().stream().filter(v -> v.scope().equals(scope) && v.connectionId().equals(connectionId)).findFirst();
    }
    @Override public void insertGrant(OAuthRefreshGrant value) { grants.put(value.id(), value); }
    @Override public boolean updateGrant(OAuthRefreshGrant value, long expected) {
        if (grant(value.scope(), value.connectionId(), false).filter(v -> v.versionNo() == expected).isEmpty()) return false;
        grants.put(value.id(), value); return true;
    }
    @Override public Optional<OAuthTokenSet> token(CredentialScope scope, String key, boolean lock) {
        return tokens.values().stream().filter(v -> v.scope().equals(scope) && v.key().hash().equals(key)).findFirst();
    }
    @Override public List<OAuthTokenSet> tokens(CredentialScope scope, Long credentialId) {
        if (rejectHistoricalReads) throw new AssertionError("Unbounded token history read");
        return tokens.values().stream().filter(v -> v.scope().equals(scope) && v.key().credentialId().equals(credentialId)).toList();
    }
    @Override public void insertToken(OAuthTokenSet value) { tokens.put(value.id(), value); }
    @Override public boolean updateToken(OAuthTokenSet value, long expected) {
        if (token(value.scope(), value.key().hash(), false).filter(v -> v.tokenVersion() == expected).isEmpty()) return false;
        tokens.put(value.id(), value); return true;
    }
    @Override public Optional<OAuthTokenOperation> operation(CredentialScope scope, Long id, boolean lock) {
        return Optional.ofNullable(operations.get(id)).filter(v -> v.scope().equals(scope));
    }
    @Override public List<OAuthTokenOperation> operations(CredentialScope scope, Long credentialId) {
        if (rejectHistoricalReads) throw new AssertionError("Unbounded operation history read");
        return operations.values().stream().filter(v -> v.scope().equals(scope) && v.key().credentialId().equals(credentialId)).toList();
    }
    @Override public AcquisitionHistory acquisitionHistory(CredentialScope scope, Long credentialId, String key, java.time.Instant since) {
        var history = operations.values().stream().filter(v -> v.scope().equals(scope) && v.key().credentialId().equals(credentialId) && v.key().hash().equals(key)).toList();
        var errors = java.util.Set.of("OAUTH_INVALID_REQUEST","OAUTH_INVALID_CLIENT","OAUTH_UNAUTHORIZED_CLIENT",
                "OAUTH_UNSUPPORTED_GRANT_TYPE","OAUTH_INVALID_SCOPE","OAUTH_INVALID_TARGET","OAUTH_TOKEN_EXPIRY_REQUIRED","OAUTH_TOKEN_SCOPE_INSUFFICIENT");
        return new AcquisitionHistory(history.stream().mapToLong(OAuthTokenOperation::generation).max().orElse(0),
                history.stream().filter(v -> v.createdAt().isAfter(since)).limit(3).count(),
                history.stream().anyMatch(v -> v.errorCode() != null && errors.contains(v.errorCode())));
    }
    @Override public Optional<OAuthTokenOperation> activeOperation(CredentialScope scope, Long credentialId, String key, Long family) {
        return operations.values().stream().filter(v -> v.scope().equals(scope) && v.key().credentialId().equals(credentialId) && v.active()
                && (family == null ? v.key().hash().equals(key) : family.equals(v.refreshGrantId()))).min(java.util.Comparator.comparing(OAuthTokenOperation::id));
    }
    @Override public List<OAuthTokenOperation> activeOperationsPage(CredentialScope scope, Long credentialId, Long connectionId, long after, int limit) {
        io.saasforge.credential.core.support.CredentialBatches.limit(limit);
        return operations.values().stream().filter(v -> v.scope().equals(scope) && v.key().credentialId().equals(credentialId)
                && v.active() && v.id() > after && (connectionId == null || connectionId.equals(v.key().connectionId())))
                .sorted(java.util.Comparator.comparing(OAuthTokenOperation::id)).limit(limit).toList();
    }
    @Override public List<OAuthTokenSet> availableTokensPage(CredentialScope scope, Long credentialId, Long connectionId, Long bindingId, long after, int limit) {
        io.saasforge.credential.core.support.CredentialBatches.limit(limit);
        return tokens.values().stream().filter(v -> v.scope().equals(scope) && v.key().credentialId().equals(credentialId)
                && v.state() == OAuthTokenSet.State.AVAILABLE && v.id() > after
                && (connectionId == null || connectionId.equals(v.key().connectionId())) && (bindingId == null || bindingId.equals(v.key().bindingId())))
                .sorted(java.util.Comparator.comparing(OAuthTokenSet::id)).limit(limit).toList();
    }
    @Override public Optional<OAuthTokenSet> usableSeed(io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey key, java.time.Instant at) {
        return tokens.values().stream().filter(v -> v.scope().equals(key.scope()) && v.key().credentialId().equals(key.credentialId())
                && v.key().owner() == io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey.Owner.CONNECTION_SEED
                && v.key().credentialVersion() == key.credentialVersion() && v.key().policyGeneration() == key.policyGeneration()
                && java.util.Objects.equals(v.key().connectionId(), key.connectionId()) && java.util.Objects.equals(v.key().connectionGeneration(), key.connectionGeneration())
                && java.util.Objects.equals(v.key().audience(), key.audience()) && java.util.Objects.equals(v.key().tlsIdentity(), key.tlsIdentity())
                && v.usableAt(at, key.scopes())).max(java.util.Comparator.comparing(OAuthTokenSet::id));
    }
    @Override public boolean hasUsableConnectionToken(io.saasforge.credential.core.model.CredentialRecord root, OAuthConnection connection, java.time.Instant at) {
        return tokens.values().stream().anyMatch(v -> v.scope().equals(root.scope()) && v.key().credentialId().equals(root.id())
                && v.key().credentialVersion() == root.currentVersion() && v.key().policyGeneration() == root.policyGeneration()
                && connection.id().equals(v.key().connectionId()) && java.util.Objects.equals(v.key().connectionGeneration(), connection.generation())
                && v.state() == OAuthTokenSet.State.AVAILABLE && at.isBefore(v.expiresAt()));
    }
    @Override public void insertOperation(OAuthTokenOperation value) { operations.put(value.id(), value); }
    @Override public boolean updateOperation(OAuthTokenOperation value, long expected) {
        if (operation(value.scope(), value.id(), false).filter(v -> v.versionNo() == expected).isEmpty()) return false;
        operations.put(value.id(), value); return true;
    }
}
