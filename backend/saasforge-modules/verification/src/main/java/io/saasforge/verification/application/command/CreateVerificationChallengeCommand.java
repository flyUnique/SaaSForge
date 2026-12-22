package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;

public record CreateVerificationChallengeCommand(
        SecurityContext context,
        VerificationChannel channel,
        VerificationPurpose purpose,
        String recipientAddress,
        String bizType,
        String bizId,
        String clientIp,
        String deviceId,
        boolean preAuth
) {
}
