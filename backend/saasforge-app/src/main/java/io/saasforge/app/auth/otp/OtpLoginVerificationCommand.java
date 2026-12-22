package io.saasforge.app.auth.otp;

import io.saasforge.security.SecurityContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.verification.domain.VerificationChannel;

public record OtpLoginVerificationCommand(
        SecurityContext entranceContext,
        AppContext appContext,
        TenantContext customerTenantContext,
        String clientCode,
        RefreshClientType refreshClientType,
        String account,
        VerificationChannel channel,
        String clientIp,
        String deviceId
) {

    public OtpLoginVerificationCommand(
            SecurityContext entranceContext,
            AppContext appContext,
            String clientCode,
            RefreshClientType refreshClientType,
            String account,
            VerificationChannel channel,
            String clientIp,
            String deviceId
    ) {
        this(entranceContext, appContext, null, clientCode, refreshClientType, account, channel, clientIp, deviceId);
    }
}
