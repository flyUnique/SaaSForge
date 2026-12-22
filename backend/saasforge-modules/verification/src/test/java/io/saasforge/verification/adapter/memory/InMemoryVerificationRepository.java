package io.saasforge.verification.adapter.memory;

import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationChallengeStatus;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ACTION_CONFIRM;
import static io.saasforge.verification.TestVerificationPurposes.CONTACT_VERIFY;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import static io.saasforge.verification.TestVerificationPurposes.EXTERNAL_ENROLLMENT;
import io.saasforge.verification.domain.VerificationSubjectType;
import io.saasforge.verification.port.VerificationRepository;
import io.saasforge.verification.port.VerificationSmsChallengeLockKeys;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

public class InMemoryVerificationRepository implements VerificationRepository {

    private final Map<Long, VerificationGrant> grantsById = new ConcurrentHashMap<>();
    private final Map<String, VerificationGrant> grantsByCodeHash = new ConcurrentHashMap<>();
    private final Map<Long, VerificationChallenge> challengesById = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> smsChallengeLocks = new ConcurrentHashMap<>();

    @Override
    public void saveGrant(VerificationGrant grant) {
        grantsById.put(grant.id(), grant);
        grantsByCodeHash.put(grant.grantCodeHash(), grant);
    }

    @Override
    public Optional<VerificationGrant> findGrantById(Long tenantId, Long grantId) {
        return Optional.ofNullable(grantsById.get(grantId))
                .filter(grant -> grant.tenantId().equals(tenantId));
    }

    @Override
    public Optional<VerificationGrant> findGrantByCodeHash(String grantCodeHash) {
        return Optional.ofNullable(grantsByCodeHash.get(grantCodeHash));
    }

    @Override
    public <T> T withSmsChallengeDecisionLocks(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose,
            String recipientHash,
            String clientIpHash,
            String deviceHash,
            Supplier<T> action
    ) {
        List<ReentrantLock> locks = VerificationSmsChallengeLockKeys.forChallengeDecision(
                        tenantId, grantId, purpose, recipientHash, clientIpHash, deviceHash
                )
                .stream()
                .map(lockKey -> smsChallengeLocks.computeIfAbsent(lockKey, ignored -> new ReentrantLock()))
                .toList();
        locks.forEach(ReentrantLock::lock);
        try {
            return action.get();
        } finally {
            List<ReentrantLock> reverseLocks = new ArrayList<>(locks);
            java.util.Collections.reverse(reverseLocks);
            reverseLocks.forEach(ReentrantLock::unlock);
        }
    }

    @Override
    public void saveChallenge(VerificationChallenge challenge) {
        challengesById.put(challenge.id(), challenge);
    }

    @Override
    public Optional<VerificationChallenge> findChallengeById(Long tenantId, Long challengeId) {
        return Optional.ofNullable(challengesById.get(challengeId))
                .filter(challenge -> challenge.tenantId().equals(tenantId));
    }

    @Override
    public Optional<VerificationChallenge> findChallengeByIdForUpdate(Long tenantId, Long challengeId) {
        return findChallengeById(tenantId, challengeId);
    }

    @Override
    public Optional<VerificationChallenge> findActiveChallengeByGrantAndPurpose(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose
    ) {
        return challengesById.values()
                .stream()
                .filter(challenge -> challenge.tenantId().equals(tenantId))
                .filter(challenge -> grantId.equals(challenge.grantId()))
                .filter(challenge -> challenge.purpose().equals(purpose))
                .filter(challenge -> challenge.status() == VerificationChallengeStatus.PENDING
                        || challenge.status() == VerificationChallengeStatus.VERIFIED)
                .max(Comparator.comparing(VerificationChallenge::createdAt)
                        .thenComparing(VerificationChallenge::id));
    }

    @Override
    public Optional<VerificationChallenge> findActiveChallengeBySubjectAction(
            Long tenantId,
            Long sourceAppId,
            VerificationPurpose purpose,
            VerificationChannel channel,
            VerificationSubjectType subjectType,
            String subjectId,
            String bizType,
            String bizId
    ) {
        if (tenantId == null || sourceAppId == null || purpose == null || channel == null || subjectType == null
                || subjectId == null) {
            return Optional.empty();
        }
        return challengesById.values()
                .stream()
                .filter(challenge -> challenge.tenantId().equals(tenantId))
                .filter(challenge -> challenge.sourceAppId().equals(sourceAppId))
                .filter(challenge -> challenge.purpose().equals(purpose))
                .filter(challenge -> challenge.channel() == channel)
                .filter(challenge -> challenge.subjectType() == subjectType)
                .filter(challenge -> subjectId.equals(challenge.subjectId()))
                .filter(challenge -> java.util.Objects.equals(bizType, challenge.bizType()))
                .filter(challenge -> java.util.Objects.equals(bizId, challenge.bizId()))
                .filter(challenge -> challenge.status() == VerificationChallengeStatus.PENDING
                        || challenge.status() == VerificationChallengeStatus.VERIFIED)
                .max(Comparator.comparing(VerificationChallenge::createdAt)
                        .thenComparing(VerificationChallenge::id));
    }

    @Override
    public List<VerificationChallenge> findRecentChallengesByRecipientHash(
            Long tenantId,
            VerificationPurpose purpose,
            String recipientHash,
            Instant since
    ) {
        return challengesById.values()
                .stream()
                .filter(challenge -> challenge.tenantId().equals(tenantId))
                .filter(challenge -> challenge.purpose().equals(purpose))
                .filter(challenge -> recipientHash.equals(challenge.recipientHash()))
                .filter(challenge -> !challenge.createdAt().isBefore(since))
                .toList();
    }

    @Override
    public List<VerificationChallenge> findRecentChallengesByClientIpHash(
            Long tenantId,
            VerificationPurpose purpose,
            String clientIpHash,
            Instant since
    ) {
        return findRecentChallenges(tenantId, purpose, clientIpHash, since, VerificationChallenge::clientIpHash);
    }

    @Override
    public List<VerificationChallenge> findRecentChallengesByDeviceHash(
            Long tenantId,
            VerificationPurpose purpose,
            String deviceHash,
            Instant since
    ) {
        return findRecentChallenges(tenantId, purpose, deviceHash, since, VerificationChallenge::deviceHash);
    }

    private List<VerificationChallenge> findRecentChallenges(
            Long tenantId,
            VerificationPurpose purpose,
            String hash,
            Instant since,
            java.util.function.Function<VerificationChallenge, String> hashExtractor
    ) {
        if (tenantId == null || purpose == null || hash == null || hash.isBlank() || since == null) {
            return List.of();
        }
        return challengesById.values()
                .stream()
                .filter(challenge -> challenge.tenantId().equals(tenantId))
                .filter(challenge -> challenge.purpose().equals(purpose))
                .filter(challenge -> hash.equals(hashExtractor.apply(challenge)))
                .filter(challenge -> !challenge.createdAt().isBefore(since))
                .toList();
    }

}
