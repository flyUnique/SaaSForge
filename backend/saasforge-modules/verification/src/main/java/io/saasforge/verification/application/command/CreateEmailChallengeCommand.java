package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationPurpose;

public record CreateEmailChallengeCommand(
        SecurityContext context,
        VerificationPurpose purpose,
        String emailAddress,
        String bizType,
        String bizId,
        String clientIp,
        String deviceId
) {
}
