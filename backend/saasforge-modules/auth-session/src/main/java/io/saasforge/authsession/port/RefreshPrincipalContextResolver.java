package io.saasforge.authsession.port;

import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

/** Rebuilds current authority from a registered identity, using business-owned adapters where needed. */
public interface RefreshPrincipalContextResolver {

    PrincipalType principalType();

    SecurityContext resolve(RefreshSessionPrincipal principal, AppContext appContext);
}
