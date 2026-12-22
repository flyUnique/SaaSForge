package io.saasforge.verification.port;

import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.domain.VerificationSubjectType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public interface VerificationRepository {

    void saveGrant(VerificationGrant grant);

    Optional<VerificationGrant> findGrantById(Long tenantId, Long grantId);

    Optional<VerificationGrant> findGrantByCodeHash(String grantCodeHash);

    <T> T withSmsChallengeDecisionLocks(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose,
            String recipientHash,
            String clientIpHash,
            String deviceHash,
            Supplier<T> action
    );

    void saveChallenge(VerificationChallenge challenge);

    Optional<VerificationChallenge> findChallengeById(Long tenantId, Long challengeId);

    Optional<VerificationChallenge> findChallengeByIdForUpdate(Long tenantId, Long challengeId);

    Optional<VerificationChallenge> findActiveChallengeByGrantAndPurpose(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose
    );

    Optional<VerificationChallenge> findActiveChallengeBySubjectAction(
            Long tenantId,
            Long sourceAppId,
            VerificationPurpose purpose,
            VerificationChannel channel,
            VerificationSubjectType subjectType,
            String subjectId,
            String bizType,
            String bizId
    );

    List<VerificationChallenge> findRecentChallengesByRecipientHash(
            Long tenantId,
            VerificationPurpose purpose,
            String recipientHash,
            Instant since
    );

    List<VerificationChallenge> findRecentChallengesByClientIpHash(
            Long tenantId,
            VerificationPurpose purpose,
            String clientIpHash,
            Instant since
    );

    List<VerificationChallenge> findRecentChallengesByDeviceHash(
            Long tenantId,
            VerificationPurpose purpose,
            String deviceHash,
            Instant since
    );

}
