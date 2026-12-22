package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.port.oauth.OAuthAttemptRepository;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class MybatisOAuthAttemptRepository implements OAuthAttemptRepository {
    private final OAuthAuthorizationAttemptMapper attempts;
    private final ObjectMapper json;
    private final io.saasforge.credential.port.CredentialEnvelopeStore envelopes;
    public MybatisOAuthAttemptRepository(OAuthAuthorizationAttemptMapper attempts, ObjectMapper json, io.saasforge.credential.port.CredentialEnvelopeStore envelopes) {
        this.envelopes=java.util.Objects.requireNonNull(envelopes);
        this.attempts = java.util.Objects.requireNonNull(attempts); this.json = java.util.Objects.requireNonNull(json);
    }
    @Override public Optional<OAuthAuthorizationAttempt> find(CredentialScope scope, Long id, boolean lock) {
        var query = scoped(scope).eq("id", CredentialValues.id(id));
        if (lock) { transaction(); query.last("FOR UPDATE"); }
        return Optional.ofNullable(attempts.selectOne(query)).map(this::domain);
    }
    @Override public Optional<OAuthAuthorizationAttempt> findPublicCallbackCandidate(Long registrationId, String stateDigest) {
        if (stateDigest == null || !stateDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("OAUTH_PROOF_DIGEST_INVALID");
        return Optional.ofNullable(attempts.selectOne(Wrappers.<OAuthAuthorizationAttemptEntity>query()
                .eq("registration_id", CredentialValues.id(registrationId)).eq("state_hash", stateDigest))).map(this::domain);
    }
    @Override public Optional<OAuthAuthorizationAttempt> findPublicCompletionCandidate(Long id) {
        return Optional.ofNullable(attempts.selectOne(Wrappers.<OAuthAuthorizationAttemptEntity>query().eq("id", CredentialValues.id(id)))).map(this::domain);
    }
    @Override public void lockInitiatingSession(CredentialScope scope, Long sessionId) {
        transaction(); attempts.lockInitiatingSession(scope.appId(), scope.tenantId(), CredentialValues.id(sessionId));
    }
    @Override public List<OAuthAuthorizationAttempt> outstandingForSession(CredentialScope scope, Long sessionId, Instant at) {
        return attempts.selectList(scoped(scope).eq("session_id", CredentialValues.id(sessionId)).gt("expires_at", at)
                .in("status", "PENDING", "CALLBACK_RECEIVED", "ACCEPTED").orderByAsc("id")).stream().map(this::domain).toList();
    }
    @Override public List<OAuthAuthorizationAttempt> forCredential(CredentialScope scope, Long credentialId) {
        return attempts.selectList(scoped(scope).eq("credential_id", CredentialValues.id(credentialId)).orderByAsc("id")).stream().map(this::domain).toList();
    }
    @Override public List<OAuthAuthorizationAttempt> activePage(CredentialScope scope, Long credentialId, Long connectionId, long after, int limit) {
        return attempts.selectList(scoped(scope).eq("credential_id", CredentialValues.id(credentialId))
                .eq(connectionId != null, "connection_id", connectionId).in("status", "PENDING", "CALLBACK_RECEIVED", "ACCEPTED")
                .gt("id", after).orderByAsc("id").last("LIMIT " + io.saasforge.credential.core.support.CredentialBatches.limit(limit)))
                .stream().map(this::domain).toList();
    }
    @Override public void insert(OAuthAuthorizationAttempt value) { transaction(); protect(value); attempts.insert(entity(value)); }
    @Override public boolean update(OAuthAuthorizationAttempt value, long expectedVersion) {
        transaction(); protect(value);
        if (value.versionNo() != Math.addExact(expectedVersion, 1)) throw new IllegalArgumentException("OAUTH_ATTEMPT_CAS_INVALID");
        var r = entity(value);
        return attempts.update(null, Wrappers.<OAuthAuthorizationAttemptEntity>update().eq("app_id", value.scope().appId()).eq("tenant_id", value.scope().tenantId())
                .eq("id", value.id()).eq("credential_id", value.credentialId()).eq("version_no", expectedVersion)
                .set("callback_proof_hash", r.getCallbackProofHash()).set("verifier_ciphertext", r.getVerifierCiphertext())
                .set("verifier_nonce", r.getVerifierNonce()).set("verifier_key_version", r.getVerifierKeyVersion())
                .set("callback_ciphertext", r.getCallbackCiphertext()).set("callback_nonce", r.getCallbackNonce()).set("callback_key_version", r.getCallbackKeyVersion())
                .set("status", r.getStatus()).set("callback_received_at", r.getCallbackReceivedAt()).set("exchange_deadline", r.getExchangeDeadline())
                .set("consumed_at", r.getConsumedAt()).set("operation_id", r.getOperationId()).set("error_code", r.getErrorCode())
                .set("version_no", r.getVersionNo()).set("execution_reference", r.getExecutionReference()).set("updated_at", r.getUpdatedAt())) == 1;
    }
    private void protect(OAuthAuthorizationAttempt value) {
        if(value.proofs().verifier()!=null) envelopes.acquireKeyReadLease(value.proofs().verifier().keyVersion());
        if(value.proofs().code()!=null) envelopes.acquireKeyReadLease(value.proofs().code().keyVersion());
    }
    private OAuthAuthorizationAttemptEntity entity(OAuthAuthorizationAttempt v) {
        var r = new OAuthAuthorizationAttemptEntity();
        r.setId(v.id()); r.setAppId(v.scope().appId()); r.setTenantId(v.scope().tenantId()); r.setCredentialId(v.credentialId()); r.setCredentialVersion(v.credentialVersion());
        r.setRegistrationId(v.registrationId()); r.setConnectionId(v.connectionId()); r.setConnectionVersion(v.connectionVersion()); r.setPolicyGeneration(v.policyGeneration());
        r.setRequestedBy(v.requestedBy()); r.setSessionId(v.sessionId()); r.setStateHash(v.proofs().stateHash()); r.setBrowserProofHash(v.proofs().browserProofHash()); r.setCallbackProofHash(v.proofs().callbackProofHash());
        r.setRequestedScopes(json.writeValueAsString(v.request().scopes().stream().sorted().toList()));
        r.setRequestedAudiences(json.writeValueAsString(v.request().audiences().stream().sorted().toList())); r.setAudience(v.request().primaryAudience()); r.setResponseMode(v.request().mode().name());
        var verifier = v.proofs().verifier(); var code = v.proofs().code();
        r.setVerifierCiphertext(verifier == null ? null : verifier.ciphertext()); r.setVerifierNonce(verifier == null ? null : verifier.nonce()); r.setVerifierKeyVersion(verifier == null ? null : verifier.keyVersion());
        r.setCallbackCiphertext(code == null ? null : code.ciphertext()); r.setCallbackNonce(code == null ? null : code.nonce()); r.setCallbackKeyVersion(code == null ? null : code.keyVersion());
        r.setStatus(v.status().name()); r.setExpiresAt(v.expiresAt()); r.setCallbackReceivedAt(v.callbackReceivedAt()); r.setExchangeDeadline(v.exchangeDeadline());
        r.setConsumedAt(v.consumedAt()); r.setOperationId(v.operationId()); r.setErrorCode(v.errorCode()); r.setVersionNo(v.versionNo()); r.setExecutionReference(v.executionReference());
        r.setCreatedAt(v.createdAt()); r.setUpdatedAt(v.updatedAt());
        return r;
    }
    private OAuthAuthorizationAttempt domain(OAuthAuthorizationAttemptEntity r) {
        return new OAuthAuthorizationAttempt(r.getId(), new CredentialScope(r.getAppId(), r.getTenantId()), r.getCredentialId(), r.getCredentialVersion(),
                r.getRegistrationId(), r.getConnectionId(), r.getConnectionVersion(), r.getPolicyGeneration(), r.getRequestedBy(), r.getSessionId(),
                new OAuthAuthorizationAttempt.Request(strings(r.getRequestedScopes()), strings(r.getRequestedAudiences()), r.getAudience(), OAuthClientConfiguration.ResponseMode.valueOf(r.getResponseMode())),
                new OAuthAuthorizationAttempt.Proofs(r.getStateHash(), r.getBrowserProofHash(), r.getCallbackProofHash(),
                        envelope(r.getVerifierCiphertext(), r.getVerifierNonce(), r.getVerifierKeyVersion()), envelope(r.getCallbackCiphertext(), r.getCallbackNonce(), r.getCallbackKeyVersion())),
                OAuthAuthorizationAttempt.Status.valueOf(r.getStatus()), r.getExpiresAt(), r.getCallbackReceivedAt(), r.getExchangeDeadline(), r.getConsumedAt(), r.getOperationId(),
                r.getErrorCode(), r.getVersionNo(), r.getExecutionReference(), r.getCreatedAt(), r.getUpdatedAt());
    }
    private Set<String> strings(String value) { return json.readValue(value, new TypeReference<Set<String>>() { }); }
    private static EncryptedCredential envelope(String value, String nonce, String key) { return value == null ? null : new EncryptedCredential(value, nonce, key); }
    private static QueryWrapper<OAuthAuthorizationAttemptEntity> scoped(CredentialScope scope) {
        return Wrappers.<OAuthAuthorizationAttemptEntity>query().eq("app_id", scope.appId()).eq("tenant_id", scope.tenantId());
    }
    private static void transaction() { if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("OAUTH_TRANSACTION_REQUIRED"); }
}
