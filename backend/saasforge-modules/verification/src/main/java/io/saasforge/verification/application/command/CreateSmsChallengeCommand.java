package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationPurpose;

public record CreateSmsChallengeCommand(
        SecurityContext context,
        VerificationPurpose purpose,
        String phoneNumber,
        String bizType,
        String bizId,
        String clientIp,
        String deviceId
) {
}
