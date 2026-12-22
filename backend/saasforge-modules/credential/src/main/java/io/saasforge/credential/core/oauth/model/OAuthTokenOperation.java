package io.saasforge.credential.core.oauth.model;

import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.security.crypto.EncryptedCredential;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/** Durable native dispatch fact. It contains no plaintext token, client secret or authorization code. */
public record OAuthTokenOperation(Long id, OAuthTokenCacheKey key, Long registrationId, Kind kind,
        Long refreshGrantId, Long refreshVersion, long generation, Long authorizationAttemptId,
        CredentialConsumerRef consumer, long consumerVersion, String usePurpose, URI resourceTarget,
        Long requestedBy, String requestedExecutionReference, Instant deadline, State state, Instant dispatchedAt,
        Instant returnedAt, Integer responseStatus, EncryptedCredential returnedResponse, String errorCode,
        long versionNo, Instant createdAt, Instant updatedAt, Revocation revocation, Integer executionTimeoutSeconds, OAuthOperationExecution execution) {
    public record Revocation(Long sessionId, EncryptedCredential token) {
        public Revocation { CredentialValues.id(sessionId); Objects.requireNonNull(token); }
        @Override public String toString() { return "OAuthRevocation[REDACTED]"; }
    }
    public enum Kind { CLIENT_CREDENTIALS, CODE_EXCHANGE, REFRESH, REVOKE }
    public enum State { PREPARED, DISPATCHED, RETURNED, PUBLISHED, FAILED, UNKNOWN, CANCELLED }
    public OAuthTokenOperation {
        CredentialValues.id(id);
        Objects.requireNonNull(key);
        CredentialValues.id(registrationId);
        Objects.requireNonNull(kind);
        CredentialValues.positiveVersion(generation);
        if (refreshGrantId != null) CredentialValues.id(refreshGrantId);
        if (refreshVersion != null && refreshVersion < 0) throw new IllegalArgumentException("OAUTH_REFRESH_VERSION_INVALID");
        if (authorizationAttemptId != null) CredentialValues.id(authorizationAttemptId);
        if (requestedBy != null) CredentialValues.id(requestedBy);
        if (key.owner() == OAuthTokenCacheKey.Owner.BINDING && (consumer == null || resourceTarget == null || usePurpose == null)) {
            throw new IllegalArgumentException("OAUTH_CONSUMER_REQUIRED");
        }
        OAuthValues.cas(consumerVersion);
        OAuthValues.execution(requestedExecutionReference);
        deadline = DatabaseTimestampPrecision.microseconds(deadline);
        Objects.requireNonNull(state);
        if (state == State.RETURNED && (returnedAt == null || responseStatus == null || returnedResponse == null)) {
            throw new IllegalArgumentException("OAUTH_RETURN_FACT_REQUIRED");
        }
        if (state != State.RETURNED && returnedResponse != null) throw new IllegalArgumentException("OAUTH_TERMINAL_SECRET_FORBIDDEN");
        if (errorCode != null && !errorCode.matches("[A-Z0-9_]{1,128}")) throw new IllegalArgumentException("OAUTH_ERROR_CODE_INVALID");
        if (kind == Kind.REVOKE && (state == State.PREPARED || state == State.DISPATCHED || state == State.RETURNED) && revocation == null
                || revocation != null && (kind != Kind.REVOKE || state != State.PREPARED && state != State.DISPATCHED && state != State.RETURNED)) {
            throw new IllegalArgumentException("OAUTH_REVOCATION_MATERIAL_INVALID");
        }
        if (executionTimeoutSeconds != null && (executionTimeoutSeconds < 1 || executionTimeoutSeconds > 30)
                || (state == State.PREPARED || state == State.DISPATCHED || state == State.RETURNED) && executionTimeoutSeconds == null) {
            throw new IllegalArgumentException("OAUTH_EXECUTION_TIMEOUT_INVALID");
        }
        if (execution != null && (executionTimeoutSeconds == null || execution.deadline().isAfter(deadline) || execution.startedAt().isBefore(createdAt)
                || execution.deadline().isAfter(execution.startedAt().plusSeconds(executionTimeoutSeconds)))) {
            throw new IllegalArgumentException("OAUTH_EXECUTION_DEADLINE_INVALID");
        }
        if ((state == State.DISPATCHED || state == State.RETURNED) && execution == null) {
            throw new IllegalArgumentException("OAUTH_EXECUTION_REQUIRED");
        }
        OAuthValues.cas(versionNo);
        OAuthValues.chronology(createdAt, updatedAt);
    }
    public CredentialScope scope() { return key.scope(); }
    /** Envelope rewrapping has its own CAS and cannot alter protocol authority or fences. */
    public boolean sameAuthority(OAuthTokenOperation other) {
        return other != null && id.equals(other.id) && key.equals(other.key) && versionNo==other.versionNo
                && registrationId.equals(other.registrationId) && kind==other.kind && generation==other.generation
                && Objects.equals(refreshGrantId,other.refreshGrantId) && Objects.equals(refreshVersion,other.refreshVersion)
                && Objects.equals(authorizationAttemptId,other.authorizationAttemptId) && Objects.equals(consumer,other.consumer)
                && consumerVersion==other.consumerVersion && Objects.equals(usePurpose,other.usePurpose) && Objects.equals(resourceTarget,other.resourceTarget)
                && Objects.equals(requestedBy,other.requestedBy) && requestedExecutionReference.equals(other.requestedExecutionReference)
                && Objects.equals(executionTimeoutSeconds, other.executionTimeoutSeconds) && Objects.equals(execution, other.execution)
                && deadline.equals(other.deadline) && state==other.state && Objects.equals(dispatchedAt,other.dispatchedAt)
                && Objects.equals(returnedAt,other.returnedAt) && Objects.equals(responseStatus,other.responseStatus)
                && Objects.equals(errorCode,other.errorCode) && createdAt.equals(other.createdAt) && updatedAt.equals(other.updatedAt)
                && Objects.equals(revocation==null ? null : revocation.sessionId(),other.revocation==null ? null : other.revocation.sessionId());
    }
    public boolean active() { return state == State.PREPARED || state == State.DISPATCHED || state == State.RETURNED; }
    public String executionReference() { return nativeExecutionReference(); }
    public String nativeExecutionReference() { return "credential-oauth-operation:" + id; }
    public Instant effectiveDeadline() { return execution == null ? deadline : execution.deadline(); }
    public Instant requestDeadline() {
        if (execution == null) throw new IllegalStateException("OAUTH_EXECUTION_REQUIRED");
        return execution.deadline();
    }
    public OAuthTokenOperation startExecution(Long jobId, int attempt, Instant now) {
        require(State.PREPARED);
        if (execution != null) throw new IllegalStateException("OAUTH_EXECUTION_ALREADY_STARTED");
        if (executionTimeoutSeconds == null || !now.isBefore(deadline)) throw new IllegalStateException("OAUTH_OPERATION_DEADLINE");
        now = DatabaseTimestampPrecision.microseconds(now);
        Instant until = now.plusSeconds(executionTimeoutSeconds);
        var started = new OAuthOperationExecution(jobId, attempt, now, until.isBefore(deadline) ? until : deadline);
        return new OAuthTokenOperation(id, key, registrationId, kind, refreshGrantId, refreshVersion, generation,
                authorizationAttemptId, consumer, consumerVersion, usePurpose, resourceTarget, requestedBy,
                requestedExecutionReference, deadline, state, dispatchedAt, returnedAt, responseStatus, returnedResponse,
                errorCode, Math.addExact(versionNo, 1), createdAt, now, revocation, executionTimeoutSeconds, started);
    }
    public OAuthTokenOperation dispatched(Instant now) {
        require(State.PREPARED);
        if (!now.isBefore(requestDeadline())) throw new IllegalStateException("OAUTH_OPERATION_DEADLINE");
        return changed(State.DISPATCHED, now, null, null, null, null, now);
    }
    public OAuthTokenOperation returned(int status, EncryptedCredential response, Instant now) {
        require(State.DISPATCHED);
        return changed(State.RETURNED, dispatchedAt, now, status, response, null, now);
    }
    public OAuthTokenOperation terminal(State next, String error, Instant now) {
        if (next == State.PREPARED || next == State.DISPATCHED || next == State.RETURNED) throw new IllegalArgumentException("OAUTH_STATE_INVALID");
        return changed(next, dispatchedAt, returnedAt, responseStatus, null, error, now);
    }
    private OAuthTokenOperation changed(State next, Instant dispatched, Instant returned, Integer httpStatus,
            EncryptedCredential response, String error, Instant now) {
        return new OAuthTokenOperation(id, key, registrationId, kind, refreshGrantId, refreshVersion, generation,
                authorizationAttemptId, consumer, consumerVersion, usePurpose, resourceTarget, requestedBy,
                requestedExecutionReference, deadline, next, dispatched, returned, httpStatus, response, error,
                Math.addExact(versionNo, 1), createdAt, now, next == State.PREPARED || next == State.DISPATCHED || next == State.RETURNED ? revocation : null, executionTimeoutSeconds, execution);
    }
    private void require(State expected) {
        if (state != expected) throw new IllegalStateException("OAUTH_OPERATION_STATE_CONFLICT");
    }
    @Override public String toString() { return "OAuthTokenOperation[id=" + id + ", state=" + state + ", material=REDACTED]"; }
}
