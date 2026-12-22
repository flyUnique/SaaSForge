package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;
import io.saasforge.credential.port.oauth.OAuthRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

public final class MybatisOAuthRepository implements OAuthRepository {
    private final OAuthClientRegistrationMapper registrations;
    private final OAuthConnectionMapper connections;
    private final OAuthRefreshGrantMapper grants;
    private final OAuthTokenSetMapper tokens;
    private final OAuthTokenOperationMapper operations;
    private final OAuthEntities entities;
    private final ObjectMapper json;
    private final io.saasforge.credential.port.CredentialEnvelopeStore envelopes;

    public MybatisOAuthRepository(OAuthClientRegistrationMapper registrations, OAuthConnectionMapper connections, OAuthRefreshGrantMapper grants, OAuthTokenSetMapper tokens, OAuthTokenOperationMapper operations, ObjectMapper json, io.saasforge.credential.port.CredentialEnvelopeStore envelopes) {
        this.envelopes=java.util.Objects.requireNonNull(envelopes);
        this.registrations = java.util.Objects.requireNonNull(registrations);
        this.connections = java.util.Objects.requireNonNull(connections);
        this.grants = java.util.Objects.requireNonNull(grants);
        this.tokens = java.util.Objects.requireNonNull(tokens);
        this.operations = java.util.Objects.requireNonNull(operations);
        this.json = java.util.Objects.requireNonNull(json);
        entities = new OAuthEntities(this.json);
    }

    @Override public Optional<OAuthClientRegistration> registration(CredentialScope scope, Long credentialId, boolean lock) {
        return Optional.ofNullable(registrations.selectOne(MybatisOAuthRepository.<OAuthClientRegistrationEntity>query(scope, lock).eq("credential_id", CredentialValues.id(credentialId)))).map(entities::domain);
    }
    @Override public Optional<OAuthClientRegistration> registrationById(CredentialScope scope,Long registrationId,boolean lock) {
        return Optional.ofNullable(registrations.selectOne(MybatisOAuthRepository.<OAuthClientRegistrationEntity>query(scope,lock).eq("id",CredentialValues.id(registrationId)))).map(entities::domain);
    }
    @Override public List<OAuthClientRegistration> registrationsUsingTlsBindings(CredentialScope scope, List<Long> bindingIds) {
        if (bindingIds.isEmpty()) return List.of();
        bindingIds.forEach(CredentialValues::id);
        return registrations.selectList(MybatisOAuthRepository.<OAuthClientRegistrationEntity>query(scope, false).in("token_tls_binding_id", bindingIds)
                .orderByAsc("credential_id")).stream().map(entities::domain).toList();
    }
    @Override public void insertRegistration(OAuthClientRegistration value) {
        requireTransaction();
        registrations.insert(entities.entity(value));
    }
    @Override public boolean updateRegistration(OAuthClientRegistration value, long expected) {
        requireTransaction();
        var row = entities.entity(value);
        var update = MybatisOAuthRepository.<OAuthClientRegistrationEntity>update(value.scope(), value.id()).eq("version_no", expected);
        update.set("issuer", row.getIssuer());
        update.set("client_id", row.getClientId());
        update.set("grant_type", row.getGrantType());
        update.set("client_authentication", row.getClientAuthentication());
        update.set("authorization_endpoint", row.getAuthorizationEndpoint());
        update.set("token_endpoint", row.getTokenEndpoint());
        update.set("revocation_endpoint", row.getRevocationEndpoint());
        update.set("redirect_uri", row.getRedirectUri());
        update.set("response_mode", row.getResponseMode());
        update.set("supports_issuer_parameter", row.getSupportsIssuerParameter());
        update.set("allowed_scopes", row.getAllowedScopes(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("allowed_audiences", row.getAllowedAudiences(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("fixed_token_ttl_seconds", row.getFixedTokenTtlSeconds());
        update.set("token_timeout_seconds", row.getTokenTimeoutSeconds());
        update.set("token_tls_binding_id", row.getTokenTlsBindingId());
        update.set("maximum_response_bytes", row.getMaximumResponseBytes());
        update.set("certificate_bound_access_tokens", row.getCertificateBoundAccessTokens());
        update.set("audience_parameter", row.getAudienceParameter());
        update.set("assertion_key_id", row.getAssertionKeyId());
        update.set("authorization_parameters", row.getAuthorizationParameters(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("allow_private_network", row.getAllowPrivateNetwork());
        update.set("policy_generation", row.getPolicyGeneration());
        update.set("version_no", row.getVersionNo());
        update.set("updated_by_type", row.getUpdatedByType());
        update.set("updated_by_id", row.getUpdatedById());
        update.set("updated_execution_reference", row.getUpdatedExecutionReference());
        update.set("updated_at", row.getUpdatedAt());
        return registrations.update(null, update) == 1;
    }

    @Override public Optional<OAuthConnection> connection(CredentialScope scope, Long id, boolean lock) {
        return Optional.ofNullable(connections.selectOne(MybatisOAuthRepository.<OAuthConnectionEntity>query(scope, lock).eq("id", CredentialValues.id(id)))).map(entities::domain);
    }
    @Override public void insertConnection(OAuthConnection value) {
        requireTransaction();
        connections.insert(entities.entity(value));
    }
    @Override public boolean updateConnection(OAuthConnection value, long expected) {
        requireTransaction();
        var row = entities.entity(value);
        var update = MybatisOAuthRepository.<OAuthConnectionEntity>update(value.scope(), value.id()).eq("version_no", expected);
        update.set("connection_code", row.getConnectionCode());
        update.set("consent_scopes", row.getConsentScopes(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("consent_audiences", row.getConsentAudiences(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("audience", row.getAudience());
        update.set("status", row.getStatus());
        update.set("generation", row.getGeneration());
        update.set("refresh_grant_id", row.getRefreshGrantId());
        update.set("authorized_tls_identity", row.getAuthorizedTlsIdentity());
        update.set("version_no", row.getVersionNo());
        update.set("updated_by_type", row.getUpdatedByType());
        update.set("updated_by_id", row.getUpdatedById());
        update.set("updated_execution_reference", row.getUpdatedExecutionReference());
        update.set("updated_at", row.getUpdatedAt());
        return connections.update(null, update) == 1;
    }

    @Override public Optional<OAuthRefreshGrant> grant(CredentialScope scope, Long connectionId, boolean lock) {
        return Optional.ofNullable(grants.selectOne(MybatisOAuthRepository.<OAuthRefreshGrantEntity>query(scope, lock).eq("connection_id", CredentialValues.id(connectionId)))).map(entities::domain);
    }
    @Override public void insertGrant(OAuthRefreshGrant value) {
        requireTransaction();
        protect(value.secret());
        grants.insert(entities.entity(value));
    }
    @Override public boolean updateGrant(OAuthRefreshGrant value, long expected) {
        requireTransaction();
        protect(value.secret());
        var row = entities.entity(value);
        var update = MybatisOAuthRepository.<OAuthRefreshGrantEntity>update(value.scope(), value.id()).eq("version_no", expected);
        update.set("refresh_version", row.getRefreshVersion());
        update.set("generation", row.getGeneration());
        update.set("ciphertext", row.getCiphertext());
        update.set("nonce", row.getNonce());
        update.set("key_version", row.getKeyVersion());
        update.set("consent_scopes", row.getConsentScopes(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("state", row.getState());
        update.set("operation_id", row.getOperationId());
        update.set("deadline", row.getDeadline());
        update.set("expires_at", row.getExpiresAt());
        update.set("version_no", row.getVersionNo());
        update.set("execution_reference", row.getExecutionReference());
        update.set("updated_at", row.getUpdatedAt());
        return grants.update(null, update) == 1;
    }

    @Override public Optional<OAuthTokenSet> token(CredentialScope scope, String cacheKey, boolean lock) {
        return Optional.ofNullable(tokens.selectOne(MybatisOAuthRepository.<OAuthTokenSetEntity>query(scope, lock).eq("cache_key", cacheKey))).map(entities::domain);
    }
    @Override public void insertToken(OAuthTokenSet value) {
        requireTransaction();
        protect(value.secret());
        tokens.insert(entities.entity(value));
    }
    @Override public boolean updateToken(OAuthTokenSet value, long expected) {
        requireTransaction();
        protect(value.secret());
        var row = entities.entity(value);
        var update = MybatisOAuthRepository.<OAuthTokenSetEntity>update(value.scope(), value.id()).eq("token_version", expected);
        update.set("token_version", row.getTokenVersion());
        update.set("ciphertext", row.getCiphertext());
        update.set("nonce", row.getNonce());
        update.set("key_version", row.getKeyVersion());
        update.set("expires_at", row.getExpiresAt());
        update.set("refresh_after", row.getRefreshAfter());
        update.set("scopes", row.getScopes(), "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler");
        update.set("state", row.getState());
        update.set("operation_id", row.getOperationId());
        update.set("execution_reference", row.getExecutionReference());
        update.set("updated_at", row.getUpdatedAt());
        return tokens.update(null, update) == 1;
    }

    @Override public Optional<OAuthTokenOperation> operation(CredentialScope scope, Long id, boolean lock) {
        return Optional.ofNullable(operations.selectOne(MybatisOAuthRepository.<OAuthTokenOperationEntity>query(scope, lock).eq("id", CredentialValues.id(id)))).map(entities::domain);
    }
    @Override public void insertOperation(OAuthTokenOperation value) {
        requireTransaction();
        protect(value.returnedResponse());
        if(value.revocation()!=null) protect(value.revocation().token());
        operations.insert(entities.entity(value));
    }
    @Override public boolean updateOperation(OAuthTokenOperation value, long expected) {
        requireTransaction();
        protect(value.returnedResponse());
        if(value.revocation()!=null) protect(value.revocation().token());
        var row = entities.entity(value);
        var update = MybatisOAuthRepository.<OAuthTokenOperationEntity>update(value.scope(), value.id()).eq("version_no", expected);
        if (value.execution() != null) {
            update.and(q -> q.isNull("execution_started_at").or(r -> r.eq("execution_job_id", row.getExecutionJobId())
                    .eq("execution_job_attempt", row.getExecutionJobAttempt()).eq("execution_started_at", row.getExecutionStartedAt())
                    .eq("execution_deadline", row.getExecutionDeadline())));
        }
        if (value.execution() == null) update.isNull("execution_started_at");
        update.set("execution_started_at", row.getExecutionStartedAt());
        update.set("execution_deadline", row.getExecutionDeadline());
        update.set("execution_job_id", row.getExecutionJobId());
        update.set("execution_job_attempt", row.getExecutionJobAttempt());
        update.set("status", row.getStatus());
        update.set("dispatched_at", row.getDispatchedAt());
        update.set("returned_at", row.getReturnedAt());
        update.set("response_status", row.getResponseStatus());
        update.set("returned_ciphertext", row.getReturnedCiphertext());
        update.set("returned_nonce", row.getReturnedNonce());
        update.set("returned_key_version", row.getReturnedKeyVersion());
        update.set("revocation_session_id", row.getRevocationSessionId());
        update.set("revocation_ciphertext", row.getRevocationCiphertext());
        update.set("revocation_nonce", row.getRevocationNonce());
        update.set("revocation_key_version", row.getRevocationKeyVersion());
        update.set("error_code", row.getErrorCode());
        update.set("version_no", row.getVersionNo());
        update.set("updated_at", row.getUpdatedAt());
        return operations.update(null, update) == 1;
    }

    @Override public List<OAuthConnection> connections(CredentialScope scope, Long credentialId) {
        return connections.selectList(MybatisOAuthRepository.<OAuthConnectionEntity>query(scope, false).eq("credential_id", CredentialValues.id(credentialId)).orderByAsc("id"))
                .stream().map(entities::domain).toList();
    }

    @Override public List<OAuthTokenSet> tokens(CredentialScope scope, Long credentialId) {
        return tokens.selectList(MybatisOAuthRepository.<OAuthTokenSetEntity>query(scope, false).eq("credential_id", CredentialValues.id(credentialId)).orderByAsc("id"))
                .stream().map(entities::domain).toList();
    }

    @Override public List<OAuthTokenOperation> operations(CredentialScope scope, Long credentialId) {
        return operations.selectList(MybatisOAuthRepository.<OAuthTokenOperationEntity>query(scope, false).eq("credential_id", CredentialValues.id(credentialId)).orderByAsc("id"))
                .stream().map(entities::domain).toList();
    }

    @Override public AcquisitionHistory acquisitionHistory(CredentialScope scope, Long credentialId, String cacheKey, java.time.Instant since) {
        return operations.acquisitionHistory(scope.appId(), scope.tenantId(), CredentialValues.id(credentialId), cacheKey, since);
    }
    @Override public Optional<OAuthTokenOperation> activeOperation(CredentialScope scope, Long credentialId, String cacheKey, Long family) {
        var q = MybatisOAuthRepository.<OAuthTokenOperationEntity>query(scope, false)
                .eq("credential_id", CredentialValues.id(credentialId)).in("status", "PREPARED", "DISPATCHED", "RETURNED");
        if (family == null) q.eq("cache_key", cacheKey); else q.eq("refresh_grant_id", CredentialValues.id(family));
        return Optional.ofNullable(operations.selectOne(q.orderByAsc("id").last("LIMIT 1"))).map(entities::domain);
    }
    @Override public List<OAuthTokenOperation> activeOperationsPage(CredentialScope scope, Long credentialId, Long connectionId, long after, int limit) {
        var q = MybatisOAuthRepository.<OAuthTokenOperationEntity>query(scope, false)
                .eq("credential_id", CredentialValues.id(credentialId)).eq(connectionId != null, "connection_id", connectionId)
                .in("status", "PREPARED", "DISPATCHED", "RETURNED").gt("id", after).orderByAsc("id");
        return operations.selectList(q.last("LIMIT " + io.saasforge.credential.core.support.CredentialBatches.limit(limit)))
                .stream().map(entities::domain).toList();
    }
    @Override public List<OAuthTokenSet> availableTokensPage(CredentialScope scope, Long credentialId, Long connectionId, Long bindingId, long after, int limit) {
        var q = MybatisOAuthRepository.<OAuthTokenSetEntity>query(scope, false)
                .eq("credential_id", CredentialValues.id(credentialId)).eq(connectionId != null, "connection_id", connectionId)
                .eq(bindingId != null, "binding_id", bindingId).eq("state", "AVAILABLE").gt("id", after).orderByAsc("id");
        return tokens.selectList(q.last("LIMIT " + io.saasforge.credential.core.support.CredentialBatches.limit(limit)))
                .stream().map(entities::domain).toList();
    }
    @Override public Optional<OAuthTokenSet> usableSeed(io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey key, java.time.Instant at) {
        var q = MybatisOAuthRepository.<OAuthTokenSetEntity>query(key.scope(), false)
                .eq("credential_id", key.credentialId()).eq("credential_version", key.credentialVersion())
                .eq("policy_generation", key.policyGeneration()).eq("cache_owner", "CONNECTION_SEED")
                .eq("connection_id", key.connectionId()).eq("connection_generation", key.connectionGeneration())
                .eq(key.audience() != null, "audience", key.audience()).isNull(key.audience() == null, "audience")
                .eq(key.tlsIdentity() != null, "tls_identity", key.tlsIdentity()).isNull(key.tlsIdentity() == null, "tls_identity")
                .eq("state", "AVAILABLE").gt("expires_at", at)
                .apply("scopes @> CAST({0} AS jsonb)", json.writeValueAsString(key.scopes())).orderByDesc("id").last("LIMIT 1");
        return Optional.ofNullable(tokens.selectOne(q)).map(entities::domain);
    }
    @Override public boolean hasUsableConnectionToken(io.saasforge.credential.core.model.CredentialRecord root, OAuthConnection connection, java.time.Instant at) {
        return !tokens.selectList(MybatisOAuthRepository.<OAuthTokenSetEntity>query(root.scope(), false).select("id")
                .eq("credential_id", root.id()).eq("credential_version", root.currentVersion()).eq("policy_generation", root.policyGeneration())
                .eq("connection_id", connection.id()).eq("connection_generation", connection.generation())
                .eq("state", "AVAILABLE").gt("expires_at", at).last("LIMIT 1")).isEmpty();
    }

    private static <T> QueryWrapper<T> query(CredentialScope scope, boolean lock) {
        var query = new QueryWrapper<T>().eq("app_id", scope.appId()).eq("tenant_id", scope.tenantId());
        if (lock) { requireTransaction(); query.last("FOR UPDATE"); }
        return query;
    }
    private static <T> UpdateWrapper<T> update(CredentialScope scope, Long id) {
        return new UpdateWrapper<T>().eq("app_id", scope.appId()).eq("tenant_id", scope.tenantId()).eq("id", CredentialValues.id(id));
    }
    private void protect(io.saasforge.security.crypto.EncryptedCredential value) { if(value!=null) envelopes.acquireKeyReadLease(value.keyVersion()); }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("OAUTH_TRANSACTION_REQUIRED");
    }
}
