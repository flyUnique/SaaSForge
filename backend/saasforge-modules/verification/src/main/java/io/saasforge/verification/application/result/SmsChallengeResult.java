package io.saasforge.verification.application.result;

import java.time.Instant;

public record SmsChallengeResult(
        Long challengeId,
        String recipientMask,
        Instant expiresAt
) {
}
