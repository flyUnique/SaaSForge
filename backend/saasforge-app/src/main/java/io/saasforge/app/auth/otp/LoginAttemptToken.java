package io.saasforge.app.auth.otp;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.verification.domain.VerificationChannel;

import java.time.Instant;

public record LoginAttemptToken(
        String token,
        Long challengeId,
        VerificationChannel channel,
        String recipientHash,
        String bizType,
        String bizId,
        Instant expiresAt,
        boolean loginAllowed,
        Long appId,
        String appCode,
        String clientCode,
        RefreshClientType refreshClientType
) {
}
