package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.service.OAuthNativeClientLease;

import java.util.Set;

/** Dedicated native code authority and atomic authorization evidence publication. It is never a wire API. */
public interface OAuthAuthorizationOperationPort {
    OAuthNativeClientLease openClient(OAuthTokenOperation operation);
    void validatePublication(OAuthTokenOperation operation);
    void publishAuthorization(OAuthTokenOperation operation, Set<String> grantedScopes);
    void operationFinished(OAuthTokenOperation operation);
    void credentialChanged(CredentialRecord previous, CredentialRecord current, String source);
}
