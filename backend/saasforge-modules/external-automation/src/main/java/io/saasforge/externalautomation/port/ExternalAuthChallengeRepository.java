package io.saasforge.externalautomation.port;

import io.saasforge.externalautomation.core.ExternalAuthChallenge;

import java.util.Optional;
import java.time.Instant;
import java.util.List;

public interface ExternalAuthChallengeRepository {

    void save(ExternalAuthChallenge challenge);

    /** Called after the persisted job/credential/account locks, or job first for secret-only expiry. */
    Optional<ExternalAuthChallenge> findByIdForUpdate(Long sourceAppId, Long tenantId, Long challengeId);

    Optional<ExternalAuthChallenge> findById(Long sourceAppId, Long tenantId, Long challengeId);

    Optional<ExternalAuthChallenge> findActiveByJobId(Long sourceAppId, Long tenantId, Long jobId);

    int countAttemptsByJobId(Long sourceAppId, Long tenantId, Long jobId);

    List<ExternalAuthChallenge> findExpiredActive(Instant now, int limit);

    /**
     * Claims expired active challenges into {@code EXPIRED} with exclusive row locks.
     */
    List<ExternalAuthChallenge> claimExpiredActive(Instant now, int limit);
}
