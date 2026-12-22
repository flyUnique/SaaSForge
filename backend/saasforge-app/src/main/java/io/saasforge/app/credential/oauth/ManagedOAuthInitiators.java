package io.saasforge.app.credential.oauth;

import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.oauth.OAuthInitiatorAuthorizationPort;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import java.util.Set;

/** Restores only the actual original session and its currently registered browser client and IAM grants. */
public final class ManagedOAuthInitiators implements OAuthInitiatorAuthorizationPort {
    private static final String PERMISSION = "credential:oauth:authorize";
    private static final Set<RefreshClientType> WEB = Set.of(RefreshClientType.ADMIN_WEB, RefreshClientType.BUSINESS_WEB);
    private final CurrentCredentialUser users;
    private final RefreshSessionService sessions;
    private final AppClientResolver clients;
    private final OAuthBrowserPolicy browser;

    public ManagedOAuthInitiators(CurrentCredentialUser users, RefreshSessionService sessions, AppClientResolver clients, OAuthBrowserPolicy browser) {
        this.users = users; this.sessions = sessions; this.clients = clients; this.browser = browser;
    }
    @Override public SecurityContext authorizeStart(SecurityContext context, String origin) {
        browser.requireOrigin(origin);
        return requireClient(users.require(context, PERMISSION), origin);
    }
    @Override public SecurityContext authorizeStatus(SecurityContext context) { return users.require(context, PERMISSION); }
    @Override public SecurityContext restore(OAuthAuthorizationAttempt attempt) {
        var current = users.restore(attempt.scope(), attempt.requestedBy(), attempt.sessionId(), PERMISSION);
        if (browser.publicOrigin() == null) throw new CredentialException(ErrorType.FORBIDDEN, "OAUTH_PUBLIC_ORIGIN_UNCONFIGURED");
        return requireClient(current, browser.publicOrigin().toString());
    }
    @Override public SecurityContext restoreRevocation(io.saasforge.credential.core.model.CredentialScope scope, Long requestedBy, Long sessionId) {
        var current = users.restore(scope, requestedBy, sessionId, PERMISSION);
        if (browser.publicOrigin() == null) throw new CredentialException(ErrorType.FORBIDDEN, "OAUTH_PUBLIC_ORIGIN_UNCONFIGURED");
        return requireClient(current, browser.publicOrigin().toString());
    }
    private SecurityContext requireClient(SecurityContext context, String origin) {
        var session = sessions.requireActiveSession(context.sessionId());
        if (!WEB.contains(session.clientType())) throw new CredentialException(ErrorType.FORBIDDEN, "OAUTH_BROWSER_CLIENT_REQUIRED");
        var client = clients.resolveRegisteredBrowserOrigin(session.clientCode(), WEB, origin);
        if (!client.appContext().appId().equals(context.appId())) throw new CredentialException(ErrorType.FORBIDDEN, "OAUTH_BROWSER_CLIENT_MISMATCH");
        return context;
    }
}
