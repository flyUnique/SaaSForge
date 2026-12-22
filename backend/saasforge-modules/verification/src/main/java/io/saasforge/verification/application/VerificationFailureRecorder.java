package io.saasforge.verification.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChallengeStatus;
import io.saasforge.verification.port.VerificationRepository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

public class VerificationFailureRecorder {
    private final VerificationRepository repository;

    public VerificationFailureRecorder(VerificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public VerificationFailureResult recordRejectedCode(
            SecurityContext context,
            Long challengeId,
            int maxAttempts,
            Instant now
    ) {
        VerificationChallenge challenge = requireChallenge(context, challengeId);
        if (challenge.status() == VerificationChallengeStatus.LOCKED) {
            return VerificationFailureResult.LOCKED;
        }
        if (challenge.status() == VerificationChallengeStatus.EXPIRED || challenge.expiredAt(now)) {
            recordExpired(context, challenge, now);
            return VerificationFailureResult.EXPIRED;
        }
        if (challenge.status() != VerificationChallengeStatus.PENDING) {
            throw VerificationException.notFound();
        }
        VerificationChallenge failed = challenge.recordFailedAttempt(maxAttempts, now);
        repository.saveChallenge(failed);
        if (failed.status() == VerificationChallengeStatus.LOCKED) {
            return VerificationFailureResult.LOCKED;
        }
        return VerificationFailureResult.CODE_INVALID;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordExpiredChallenge(SecurityContext context, Long challengeId, Instant now) {
        recordExpired(context, requireChallenge(context, challengeId), now);
    }

    private VerificationChallenge requireChallenge(SecurityContext context, Long challengeId) {
        SecurityContext trusted = Objects.requireNonNull(context, "context must not be null");
        return repository.findChallengeByIdForUpdate(trusted.tenantId(), challengeId)
                .filter(challenge -> challenge.sourceAppId().equals(trusted.appId()))
                .orElseThrow(VerificationException::notFound);
    }

    private void recordExpired(SecurityContext context, VerificationChallenge challenge, Instant now) {
        VerificationChallenge expired = challenge.status() == VerificationChallengeStatus.PENDING
                || challenge.status() == VerificationChallengeStatus.VERIFIED
                ? challenge.markExpired(now)
                : challenge;
        repository.saveChallenge(expired);
    }
}
