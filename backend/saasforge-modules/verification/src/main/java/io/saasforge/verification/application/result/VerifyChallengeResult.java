package io.saasforge.verification.application.result;

public record VerifyChallengeResult(
        Long challengeId,
        boolean verified,
        String recipientMask
) {
}
