package io.saasforge.authsession.port;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
public interface ExternalSessionAuthority {
    void requireForCreation(RefreshSessionPrincipal principal, AppContext app);
    void requireCurrent(RefreshSessionPrincipal principal, AppContext app);

    /**
     * Consumes a context freshly rebuilt from current authoritative subject and membership facts.
     * A persisted snapshot or Token payload must never be supplied here. Implementations may reuse
     * these facts; external identity, authentication version and client checks remain current reads.
     * The context may belong to an authorized target tenant during a tenant switch.
     */
    default void requireCurrentContext(RefreshSessionPrincipal principal, SecurityContext current) {
        requireCurrent(principal, current.appContext());
    }
}
