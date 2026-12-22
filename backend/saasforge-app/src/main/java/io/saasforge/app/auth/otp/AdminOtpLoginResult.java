package io.saasforge.app.auth.otp;

import io.saasforge.app.auth.token.IssuedAuthToken;
import io.saasforge.app.auth.token.IssuedTenantSelectionToken;
import io.saasforge.authsession.application.IssuedRefreshSession;
import io.saasforge.security.TenantContext;

import java.util.List;

public record AdminOtpLoginResult(
        OtpAdminLoginStatus status,
        IssuedAuthToken authToken,
        IssuedRefreshSession refreshSession,
        IssuedTenantSelectionToken selectionToken,
        List<TenantContext> tenants
) {

    public AdminOtpLoginResult {
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        tenants = tenants == null ? List.of() : List.copyOf(tenants);
    }

    public static AdminOtpLoginResult from(io.saasforge.app.auth.application.AdminLoginOutcome outcome) {
        return switch (outcome.status()) {
            case AUTHENTICATED -> authenticated(outcome.authToken(), outcome.refreshSession());
            case TENANT_SELECTION_REQUIRED -> tenantSelection(outcome.selectionToken(), outcome.tenants());
        };
    }

    public static AdminOtpLoginResult authenticated(IssuedAuthToken authToken, IssuedRefreshSession refreshSession) {
        return new AdminOtpLoginResult(OtpAdminLoginStatus.AUTHENTICATED, authToken, refreshSession, null, List.of());
    }

    public static AdminOtpLoginResult tenantSelection(
            IssuedTenantSelectionToken selectionToken,
            List<TenantContext> tenants
    ) {
        return new AdminOtpLoginResult(OtpAdminLoginStatus.TENANT_SELECTION_REQUIRED, null, null, selectionToken, tenants);
    }
}
