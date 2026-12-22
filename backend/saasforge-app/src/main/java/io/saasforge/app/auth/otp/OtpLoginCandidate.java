package io.saasforge.app.auth.otp;

import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.domain.VerificationChannel;

public record OtpLoginCandidate(
        PrincipalType principalType,
        Long principalId,
        TenantContext tenantContext,
        VerificationChannel channel,
        String recipientAddress
) {
}
