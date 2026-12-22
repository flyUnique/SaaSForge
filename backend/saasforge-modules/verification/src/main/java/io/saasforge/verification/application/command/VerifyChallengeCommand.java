package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationPurpose;

public record VerifyChallengeCommand(
        SecurityContext context,
        Long challengeId,
        String code,
        VerificationPurpose purpose,
        String bizType,
        String bizId,
        boolean preAuth
) {

    public VerifyChallengeCommand {
        if (context == null || purpose == null || challengeId == null || challengeId <= 0
                || code == null || code.isBlank()) {
            throw new IllegalArgumentException("verification requires context, challenge, code and explicit purpose");
        }
    }
}
