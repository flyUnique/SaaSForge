package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.security.crypto.EncryptedCredential;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** One connection-wide fence. Version zero means that no refresh material has ever been issued. */
public record OAuthRefreshGrant(Long id,CredentialScope scope,Long connectionId,long refreshVersion,long generation,
        EncryptedCredential secret,Set<String> consentScopes,State state,Long operationId,Instant deadline,
        Instant expiresAt,long versionNo,String executionReference,Instant createdAt,Instant updatedAt) {
    public enum State { READY, IN_FLIGHT, NO_REFRESH_TOKEN, REAUTH_REQUIRED, REVOKED }
    public OAuthRefreshGrant {
        CredentialValues.id(id);
        Objects.requireNonNull(scope);
        CredentialValues.id(connectionId);
        if (refreshVersion < 0 || secret != null && refreshVersion == 0) throw new IllegalArgumentException("OAUTH_REFRESH_VERSION_INVALID");
        CredentialValues.positiveVersion(generation);
        consentScopes = OAuthScopes.validated(consentScopes);
        Objects.requireNonNull(state);
        if (state == State.READY && secret == null || (state == State.NO_REFRESH_TOKEN || state == State.REAUTH_REQUIRED || state == State.REVOKED)
                && secret != null || state == State.IN_FLIGHT && (operationId == null || deadline == null)) {
            throw new IllegalArgumentException("OAUTH_REFRESH_STATE_INVALID");
        }
        if (operationId != null) CredentialValues.id(operationId);
        OAuthValues.cas(versionNo);
        OAuthValues.execution(executionReference);
        OAuthValues.chronology(createdAt,updatedAt);
    }
    public OAuthRefreshGrant claim(Long operation,Instant until,String execution,Instant at) {
        if (state == State.IN_FLIGHT || state == State.REVOKED) throw new IllegalStateException("OAUTH_OPERATION_BUSY");
        return new OAuthRefreshGrant(id,scope,connectionId,refreshVersion,Math.addExact(generation,1),secret,consentScopes,
                State.IN_FLIGHT,operation,until,expiresAt,Math.addExact(versionNo,1),execution,createdAt,at);
    }
    public OAuthRefreshGrant executionDeadline(Long operation, long expectedGeneration, Instant until, String execution, Instant at) {
        if (state != State.IN_FLIGHT || !Objects.equals(operationId, operation) || generation != expectedGeneration) {
            throw new IllegalStateException("OAUTH_FENCE_STALE");
        }
        return new OAuthRefreshGrant(id, scope, connectionId, refreshVersion, generation, secret, consentScopes,
                state, operationId, until, expiresAt, Math.addExact(versionNo, 1), execution, createdAt, at);
    }
    public OAuthRefreshGrant resolve(long materialVersion,EncryptedCredential material,Set<String> consent,Instant expiry,
            State next,String execution,Instant at) {
        return new OAuthRefreshGrant(id,scope,connectionId,materialVersion,generation,material,consent,next,null,null,
                expiry,Math.addExact(versionNo,1),execution,createdAt,at);
    }
    public OAuthRefreshGrant invalidate(State next,String execution,Instant at) {
        if (next != State.REVOKED && next != State.REAUTH_REQUIRED) throw new IllegalArgumentException("OAUTH_REFRESH_STATE_INVALID");
        return new OAuthRefreshGrant(id,scope,connectionId,refreshVersion,Math.addExact(generation,1),null,consentScopes,next,
                null,null,expiresAt,Math.addExact(versionNo,1),execution,createdAt,at);
    }
    @Override public String toString() { return "OAuthRefreshGrant[id="+id+", state="+state+", material=REDACTED]"; }
}
