package io.saasforge.verification.application.result;

import io.saasforge.verification.domain.VerificationPurpose;

public record VerificationConsumptionResult(
        Long challengeId,
        String recipientAddress,
        String recipientMask,
        VerificationPurpose purpose,
        String bizType,
        String bizId
) {
}
