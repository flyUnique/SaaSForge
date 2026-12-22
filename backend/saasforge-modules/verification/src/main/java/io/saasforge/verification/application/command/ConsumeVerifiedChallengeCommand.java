package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;

public record ConsumeVerifiedChallengeCommand(
        SecurityContext context,
        VerificationPurpose purpose,
        String bizType,
        String bizId,
        Long challengeId,
        VerificationChannel expectedChannel,
        String expectedRecipientAddress,
        boolean preAuth
) {

    public ConsumeVerifiedChallengeCommand(
            SecurityContext context,
            VerificationPurpose purpose,
            String bizType,
            String bizId,
            Long challengeId
    ) {
        this(context, purpose, bizType, bizId, challengeId, null, null, false);
    }

    public ConsumeVerifiedChallengeCommand(
            SecurityContext context,
            VerificationPurpose purpose,
            String bizType,
            String bizId,
            Long challengeId,
            VerificationChannel expectedChannel,
            String expectedRecipientAddress
    ) {
        this(context, purpose, bizType, bizId, challengeId, expectedChannel, expectedRecipientAddress, false);
    }
}
