package io.saasforge.app.auth.application;
import io.saasforge.app.auth.token.IssuedAuthToken;
import io.saasforge.app.auth.token.IssuedTenantSelectionToken;
import io.saasforge.authsession.application.IssuedRefreshSession;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Objects;
public record AdminLoginOutcome(Status status, IssuedAuthToken authToken, IssuedRefreshSession refreshSession,
        IssuedTenantSelectionToken selectionToken, List<TenantContext> tenants) {
    public enum Status { AUTHENTICATED, TENANT_SELECTION_REQUIRED }
    public AdminLoginOutcome {
        Objects.requireNonNull(status); tenants = List.copyOf(tenants);
        if (status == Status.AUTHENTICATED && (authToken == null || refreshSession == null || selectionToken != null)
                || status == Status.TENANT_SELECTION_REQUIRED && (authToken != null || refreshSession != null || selectionToken == null || tenants.isEmpty())) {
            throw new IllegalArgumentException("Invalid login outcome");
        }
    }
    public static AdminLoginOutcome authenticated(IssuedAuthToken token, IssuedRefreshSession session) {
        return new AdminLoginOutcome(Status.AUTHENTICATED, token, session, null, List.of());
    }
    public static AdminLoginOutcome selectionRequired(IssuedTenantSelectionToken token, List<TenantContext> tenants) {
        return new AdminLoginOutcome(Status.TENANT_SELECTION_REQUIRED, null, null, token, tenants);
    }
}
