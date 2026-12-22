package io.saasforge.app.auth.otp;

import io.saasforge.security.SecurityContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
import io.saasforge.authsession.domain.RefreshClientType;

public record OtpLoginCodeCommand(
        SecurityContext entranceContext,
        AppContext appContext,
        TenantContext customerTenantContext,
        String clientCode,
        RefreshClientType refreshClientType,
        String loginAttemptToken,
        String code
) {

    public OtpLoginCodeCommand(
            SecurityContext entranceContext,
            AppContext appContext,
            String clientCode,
            RefreshClientType refreshClientType,
            String loginAttemptToken,
            String code
    ) {
        this(entranceContext, appContext, null, clientCode, refreshClientType, loginAttemptToken, code);
    }
}
