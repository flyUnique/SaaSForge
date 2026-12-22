package io.saasforge.verification.application.result;

import io.saasforge.verification.domain.VerificationChannel;

import java.time.Instant;

public record VerificationChallengeResult(
        Long challengeId,
        VerificationChannel channel,
        String recipientMask,
        Instant expiresAt
) {

    public VerificationChallengeResult(Long challengeId, String recipientMask, Instant expiresAt) {
        this(challengeId, null, recipientMask, expiresAt);
    }
}
