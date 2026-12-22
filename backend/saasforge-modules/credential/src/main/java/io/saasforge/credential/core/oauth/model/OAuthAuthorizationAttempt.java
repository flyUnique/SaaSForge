package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.security.crypto.EncryptedCredential;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** Authorization evidence, original requester/session, and short-lived encrypted protocol material. */
public record OAuthAuthorizationAttempt(Long id, CredentialScope scope, Long credentialId, long credentialVersion,
        Long registrationId, Long connectionId, long connectionVersion, long policyGeneration, Long requestedBy, Long sessionId,
        Request request, Proofs proofs, Status status, Instant expiresAt, Instant callbackReceivedAt, Instant exchangeDeadline,
        Instant consumedAt, Long operationId, String errorCode, long versionNo, String executionReference, Instant createdAt, Instant updatedAt) {
    public enum Status { PENDING, CALLBACK_RECEIVED, ACCEPTED, SUCCEEDED, FAILED, EXPIRED }
    public record Request(Set<String> scopes, Set<String> audiences, String primaryAudience, OAuthClientConfiguration.ResponseMode mode) {
        public Request {
            scopes = OAuthScopes.validated(scopes);
            audiences = OAuthValues.audiences(audiences);
            if (primaryAudience != null && !audiences.contains(primaryAudience)) throw new IllegalArgumentException("OAUTH_AUDIENCE_INVALID");
            Objects.requireNonNull(mode);
        }
    }
    public record Proofs(String stateHash, String browserProofHash, String callbackProofHash, EncryptedCredential verifier, EncryptedCredential code) {
        public Proofs {
            digest(stateHash); digest(browserProofHash);
            if (callbackProofHash != null) digest(callbackProofHash);
        }
        public Proofs withoutMaterials() { return new Proofs(stateHash, browserProofHash, callbackProofHash, null, null); }
        @Override public String toString() { return "OAuthAttemptProofs[REDACTED]"; }
    }
    public OAuthAuthorizationAttempt {
        CredentialValues.id(id); Objects.requireNonNull(scope); CredentialValues.id(credentialId);
        CredentialValues.positiveVersion(credentialVersion); CredentialValues.id(registrationId); CredentialValues.id(connectionId);
        OAuthValues.cas(connectionVersion); CredentialValues.positiveVersion(policyGeneration); CredentialValues.id(requestedBy); CredentialValues.id(sessionId);
        Objects.requireNonNull(request); Objects.requireNonNull(proofs); Objects.requireNonNull(status); Objects.requireNonNull(expiresAt);
        OAuthValues.cas(versionNo); OAuthValues.execution(executionReference); OAuthValues.chronology(createdAt, updatedAt);
        if (!expiresAt.equals(createdAt.plusSeconds(600))) throw new IllegalArgumentException("OAUTH_ATTEMPT_EXPIRY_INVALID");
        if (operationId != null) CredentialValues.id(operationId);
        if (errorCode != null && !errorCode.matches("OAUTH_[A-Z0-9_]{1,120}")) throw new IllegalArgumentException("OAUTH_ERROR_CODE_INVALID");
        if (status == Status.PENDING && (proofs.verifier() == null || proofs.code() != null || proofs.callbackProofHash() != null)) throw invalid();
        if (status == Status.CALLBACK_RECEIVED && (proofs.callbackProofHash() == null || callbackReceivedAt == null || exchangeDeadline == null
                || proofs.verifier() == null || (proofs.code() == null) == (errorCode == null))) throw invalid();
        if (exchangeDeadline != null && (callbackReceivedAt == null || exchangeDeadline.isAfter(expiresAt)
                || exchangeDeadline.isAfter(callbackReceivedAt.plusSeconds(60)) || !exchangeDeadline.isAfter(callbackReceivedAt))) throw invalid();
        if (status == Status.ACCEPTED && (operationId == null || consumedAt == null)) throw invalid();
        if (terminal(status) && (proofs.code() != null || proofs.verifier() != null)) throw invalid();
    }
    public OAuthAuthorizationAttempt received(Proofs candidate, String error, Instant deadline, String source, Instant now) {
        require(Status.PENDING);
        if (!proofs.stateHash().equals(candidate.stateHash()) || !proofs.browserProofHash().equals(candidate.browserProofHash())) throw invalid();
        return changed(candidate, Status.CALLBACK_RECEIVED, now, deadline, null, null, error, source, now);
    }
    public OAuthAuthorizationAttempt accept(Long operation, String source, Instant now) {
        require(Status.CALLBACK_RECEIVED);
        CredentialValues.id(operation);
        if (errorCode != null) throw invalid();
        return changed(proofs, Status.ACCEPTED, callbackReceivedAt, exchangeDeadline, now, operation, null, source, now);
    }
    public OAuthAuthorizationAttempt terminal(Status next, String error, String source, Instant now) {
        if (terminal(status) || !terminal(next)) throw new IllegalStateException("OAUTH_ATTEMPT_STATE_CONFLICT");
        return changed(proofs.withoutMaterials(), next, callbackReceivedAt, exchangeDeadline, consumedAt, operationId, error, source, now);
    }
    public OAuthAuthorizationAttempt clearExchangeMaterial(String source, Instant now) {
        require(Status.ACCEPTED);
        if (proofs.verifier() == null && proofs.code() == null) return this;
        return changed(proofs.withoutMaterials(), status, callbackReceivedAt, exchangeDeadline, consumedAt, operationId, errorCode, source, now);
    }
    public boolean terminal() { return terminal(status); }
    private OAuthAuthorizationAttempt changed(Proofs nextProofs, Status next, Instant received, Instant deadline, Instant consumed,
            Long operation, String error, String source, Instant now) {
        return new OAuthAuthorizationAttempt(id, scope, credentialId, credentialVersion, registrationId, connectionId, connectionVersion,
                policyGeneration, requestedBy, sessionId, request, nextProofs, next, expiresAt, received, deadline, consumed, operation, error,
                Math.addExact(versionNo, 1), source, createdAt, now);
    }
    private void require(Status expected) { if (status != expected) throw new IllegalStateException("OAUTH_ATTEMPT_STATE_CONFLICT"); }
    private static boolean terminal(Status value) { return value == Status.SUCCEEDED || value == Status.FAILED || value == Status.EXPIRED; }
    private static void digest(String value) { if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("OAUTH_PROOF_DIGEST_INVALID"); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("OAUTH_ATTEMPT_FACT_INVALID"); }
    @Override public String toString() { return "OAuthAuthorizationAttempt[id=" + id + ", status=" + status + ", material=REDACTED]"; }
}
