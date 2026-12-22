package io.saasforge.credential.adapter.oauth;

import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.OAuthNativeClientLease;
import io.saasforge.credential.port.oauth.OAuthAuthorizationOperationPort;
import io.saasforge.error.ErrorType;

import java.util.Set;

/** Code execution fails closed without its scoped evidence store; emergency stopping remains available. */
public final class UnavailableOAuthAuthorizationOperations implements OAuthAuthorizationOperationPort {
    @Override public OAuthNativeClientLease openClient(OAuthTokenOperation operation) { throw unavailable(); }
    @Override public void validatePublication(OAuthTokenOperation operation) { throw unavailable(); }
    @Override public void publishAuthorization(OAuthTokenOperation operation, Set<String> scopes) { throw unavailable(); }
    @Override public void operationFinished(OAuthTokenOperation operation) { }
    @Override public void credentialChanged(CredentialRecord previous, CredentialRecord current, String source) { }
    private static CredentialException unavailable() { return new CredentialException(ErrorType.CONFLICT, "OAUTH_AUTHORIZATION_UNAVAILABLE"); }
}
