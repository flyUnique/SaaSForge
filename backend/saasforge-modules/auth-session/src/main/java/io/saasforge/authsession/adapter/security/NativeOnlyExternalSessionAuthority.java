package io.saasforge.authsession.adapter.security;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.authsession.port.ExternalSessionAuthority;
import io.saasforge.security.AppContext;
/** Standalone module accepts native origins; external origins require an explicit authority adapter. */
public final class NativeOnlyExternalSessionAuthority implements ExternalSessionAuthority {
    public void requireForCreation(RefreshSessionPrincipal principal, AppContext app) { requireCurrent(principal, app); }
    public void requireCurrent(RefreshSessionPrincipal principal, AppContext app) {
        if (principal.origin().external()) { throw new RefreshSessionException(RefreshSessionFailure.INVALID, "External authentication authority unavailable"); }
    }
}
