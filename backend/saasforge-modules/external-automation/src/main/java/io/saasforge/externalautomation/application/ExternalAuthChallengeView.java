package io.saasforge.externalautomation.application;

import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;

import java.time.Instant;

public record ExternalAuthChallengeView(
        Long challengeId,
        Long externalSiteAccountId,
        Long jobId,
        ExternalAuthChallengeType type,
        ExternalAuthChallengeStatus status,
        Instant expiresAt,
        int attemptCount,
        Instant createdAt,
        Instant updatedAt
) {
    public static ExternalAuthChallengeView from(ExternalAuthChallenge challenge) {
        return new ExternalAuthChallengeView(challenge.challengeId(), challenge.externalSiteAccountId(), challenge.jobId(), challenge.type(),
                challenge.status(), challenge.expiresAt(), challenge.attemptCount(), challenge.createdAt(), challenge.updatedAt());
    }
}
