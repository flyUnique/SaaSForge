package io.saasforge.app.auth.adapter;

import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.port.RefreshPrincipalContextResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class IamRefreshPrincipalContextResolver implements RefreshPrincipalContextResolver {

    private final IamAuthenticationService authentication;

    public IamRefreshPrincipalContextResolver(IamAuthenticationService authentication) {
        this.authentication = Objects.requireNonNull(authentication, "authentication must not be null");
    }

    @Override
    public PrincipalType principalType() {
        return PrincipalType.SYS_USER;
    }

    @Override
    public SecurityContext resolve(RefreshSessionPrincipal principal, AppContext appContext) {
        return authentication.createSecurityContext(principal.principalId(), principal.tenantId(), appContext);
    }
}
