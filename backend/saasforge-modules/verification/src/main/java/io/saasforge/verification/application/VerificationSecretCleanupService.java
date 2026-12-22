package io.saasforge.verification.application;

import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationGrantMapper;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Owns credential expiry and erasure independently of ordinary resource retention. */
public class VerificationSecretCleanupService {
    public static final Set<String> GRANT_STATUSES = Set.of("USED", "EXPIRED", "REVOKED");
    public static final Set<String> CHALLENGE_STATUSES = Set.of("CONSUMED", "EXPIRED", "LOCKED", "CANCELLED");
    private final VerificationGrantMapper grants;
    private final VerificationChallengeMapper challenges;

    public VerificationSecretCleanupService(VerificationGrantMapper grants, VerificationChallengeMapper challenges) {
        this.grants = grants;
        this.challenges = challenges;
    }

    /** Returns the selected count; a full batch must be resumed to drain the remaining candidates. */
    @Transactional
    public int expireAndClearBatch(Instant now, int limit) {
        Objects.requireNonNull(now, "now must not be null");
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        var candidates = challenges.findPlatformDueSecrets(now, limit);
        for (var candidate : candidates) {
            expireAndClear(candidate.tenantId(), candidate.sourceAppId(), now, GRANT_STATUSES,
                    CHALLENGE_STATUSES, List.of(candidate.resourceId()));
        }
        return candidates.size();
    }

    @Transactional
    public long expireAndClear(Long tenantId, Long appId, Instant now, Set<String> grantStatuses,
            Set<String> challengeStatuses, List<Long> resourceIds) {
        int clearedGrants = grants.clearTerminalSecrets(tenantId, appId, grantStatuses, now, resourceIds);
        int clearedChallenges = challenges.clearTerminalSecrets(tenantId, appId, challengeStatuses, now, resourceIds);
        return (long) clearedGrants + clearedChallenges;
    }
}
