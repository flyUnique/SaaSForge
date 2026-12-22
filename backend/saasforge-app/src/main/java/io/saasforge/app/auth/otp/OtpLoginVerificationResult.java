package io.saasforge.app.auth.otp;

import java.time.Instant;

public record OtpLoginVerificationResult(
        String loginAttemptToken,
        String recipientMask,
        Instant expiresAt,
        boolean loginAllowed
) {
}
