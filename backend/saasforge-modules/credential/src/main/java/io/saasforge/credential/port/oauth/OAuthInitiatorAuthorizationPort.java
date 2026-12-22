package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.security.SecurityContext;

/** App adapter validates the actual registered client, session, user membership and current OAuth permission. */
public interface OAuthInitiatorAuthorizationPort {
    SecurityContext authorizeStart(SecurityContext context, String browserOrigin);
    SecurityContext authorizeStatus(SecurityContext context);
    SecurityContext restore(OAuthAuthorizationAttempt attempt);
    default SecurityContext restoreRevocation(io.saasforge.credential.core.model.CredentialScope scope, Long requestedBy, Long sessionId) {
        throw new io.saasforge.credential.core.service.CredentialException(io.saasforge.error.ErrorType.FORBIDDEN, "OAUTH_INITIATOR_AUTHORITY_UNAVAILABLE");
    }
}
