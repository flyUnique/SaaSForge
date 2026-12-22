package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.security.crypto.EncryptedCredential;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record OAuthTokenSet(Long id,OAuthTokenCacheKey key,long tokenVersion,EncryptedCredential secret,Instant expiresAt,
        Instant refreshAfter,Set<String> scopes,State state,Long operationId,String executionReference,Instant createdAt,Instant updatedAt) {
    public enum State { AVAILABLE, INVALIDATED, DESTROYED }
    public OAuthTokenSet {
        CredentialValues.id(id);
        Objects.requireNonNull(key);
        CredentialValues.positiveVersion(tokenVersion);
        Objects.requireNonNull(expiresAt);
        Objects.requireNonNull(refreshAfter);
        if (refreshAfter.isAfter(expiresAt)) throw new IllegalArgumentException("OAUTH_REFRESH_WINDOW_INVALID");
        scopes = OAuthScopes.validated(scopes);
        Objects.requireNonNull(state);
        if (state == State.AVAILABLE && secret == null || state != State.AVAILABLE && secret != null) {
            throw new IllegalArgumentException("OAUTH_TOKEN_STATE_INVALID");
        }
        CredentialValues.id(operationId);
        OAuthValues.execution(executionReference);
        OAuthValues.chronology(createdAt,updatedAt);
    }
    public CredentialScope scope() { return key.scope(); }
    public boolean usableAt(Instant at,Set<String> required) {
        return state == State.AVAILABLE && at.isBefore(expiresAt) && scopes.containsAll(required);
    }
    public OAuthTokenSet invalidate(String execution,Instant at) {
        return new OAuthTokenSet(id,key,tokenVersion,null,expiresAt,refreshAfter,scopes,State.INVALIDATED,operationId,execution,createdAt,at);
    }
    @Override public String toString() { return "OAuthTokenSet[id="+id+", state="+state+", material=REDACTED]"; }
}
