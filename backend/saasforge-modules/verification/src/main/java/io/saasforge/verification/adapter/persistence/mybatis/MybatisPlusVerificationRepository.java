package io.saasforge.verification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChallengeStatus;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.domain.VerificationSubjectType;
import io.saasforge.verification.port.VerificationSmsChallengeLockKeys;
import io.saasforge.verification.port.VerificationRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public class MybatisPlusVerificationRepository implements VerificationRepository {

    private final VerificationGrantMapper grantMapper;
    private final VerificationChallengeMapper challengeMapper;

    public MybatisPlusVerificationRepository(
            VerificationGrantMapper grantMapper,
            VerificationChallengeMapper challengeMapper
    ) {
        this.grantMapper = Objects.requireNonNull(grantMapper, "grantMapper must not be null");
        this.challengeMapper = Objects.requireNonNull(challengeMapper, "challengeMapper must not be null");

    }

    @Override
    public void saveGrant(VerificationGrant grant) {
        MybatisPlusRepositorySupport.upsertById(grantMapper, VerificationEntityConverter.toGrantEntity(grant));
    }

    @Override
    public Optional<VerificationGrant> findGrantById(Long tenantId, Long grantId) {
        if (tenantId == null || grantId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(grantMapper.selectOne(Wrappers.<VerificationGrantEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("id", grantId)))
                .map(VerificationEntityConverter::toGrant);
    }

    @Override
    public Optional<VerificationGrant> findGrantByCodeHash(String grantCodeHash) {
        if (grantCodeHash == null || grantCodeHash.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(grantMapper.selectOne(Wrappers.<VerificationGrantEntity>query()
                        .eq("grant_code_hash", grantCodeHash.trim())))
                .map(VerificationEntityConverter::toGrant);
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
        Objects.requireNonNull(action, "action must not be null");
        VerificationSmsChallengeLockKeys.forChallengeDecision(
                        tenantId, grantId, purpose, recipientHash, clientIpHash, deviceHash
                )
                .forEach(grantMapper::acquireSmsChallengeDecisionLock);
        return action.get();
    }

    @Override
    public void saveChallenge(VerificationChallenge challenge) {
        MybatisPlusRepositorySupport.upsertById(challengeMapper, VerificationEntityConverter.toChallengeEntity(challenge));
    }

    @Override
    public Optional<VerificationChallenge> findChallengeById(Long tenantId, Long challengeId) {
        if (tenantId == null || challengeId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(challengeMapper.selectOne(Wrappers.<VerificationChallengeEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("id", challengeId)))
                .map(VerificationEntityConverter::toChallenge);
    }

    @Override
    public Optional<VerificationChallenge> findChallengeByIdForUpdate(Long tenantId, Long challengeId) {
        if (tenantId == null || challengeId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(challengeMapper.selectByTenantAndIdForUpdate(tenantId, challengeId))
                .map(VerificationEntityConverter::toChallenge);
    }

    @Override
    public Optional<VerificationChallenge> findActiveChallengeByGrantAndPurpose(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose
    ) {
        if (tenantId == null || grantId == null || purpose == null) {
            return Optional.empty();
        }
        return challengeMapper.selectList(Wrappers.<VerificationChallengeEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("grant_id", grantId)
                        .eq("purpose", purpose.value())
                        .in("status", VerificationChallengeStatus.PENDING.name(), VerificationChallengeStatus.VERIFIED.name())
                        .orderByDesc("created_at")
                        .orderByDesc("id"))
                .stream()
                .findFirst()
                .map(VerificationEntityConverter::toChallenge);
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
                || subjectId == null || subjectId.isBlank()) {
            return Optional.empty();
        }
        return challengeMapper.selectList(Wrappers.<VerificationChallengeEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .eq("purpose", purpose.value())
                        .eq("channel", channel.name())
                        .eq("subject_type", subjectType.name())
                        .eq("subject_id", subjectId.trim())
                        .eq(bizType != null, "biz_type", bizType)
                        .isNull(bizType == null, "biz_type")
                        .eq(bizId != null, "biz_id", bizId)
                        .isNull(bizId == null, "biz_id")
                        .in("status", VerificationChallengeStatus.PENDING.name(), VerificationChallengeStatus.VERIFIED.name())
                        .orderByDesc("created_at")
                        .orderByDesc("id"))
                .stream()
                .findFirst()
                .map(VerificationEntityConverter::toChallenge);
    }

    @Override
    public List<VerificationChallenge> findRecentChallengesByRecipientHash(
            Long tenantId,
            VerificationPurpose purpose,
            String recipientHash,
            Instant since
    ) {
        if (tenantId == null || purpose == null || recipientHash == null || recipientHash.isBlank() || since == null) {
            return List.of();
        }
        return challengeMapper.selectList(Wrappers.<VerificationChallengeEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("purpose", purpose.value())
                        .eq("recipient_hash", recipientHash.trim())
                        .ge("created_at", since)
                        .orderByDesc("created_at")
                        .orderByDesc("id"))
                .stream()
                .map(VerificationEntityConverter::toChallenge)
                .toList();
    }

    @Override
    public List<VerificationChallenge> findRecentChallengesByClientIpHash(
            Long tenantId,
            VerificationPurpose purpose,
            String clientIpHash,
            Instant since
    ) {
        return findRecentChallengesByHash(tenantId, purpose, "client_ip_hash", clientIpHash, since);
    }

    @Override
    public List<VerificationChallenge> findRecentChallengesByDeviceHash(
            Long tenantId,
            VerificationPurpose purpose,
            String deviceHash,
            Instant since
    ) {
        return findRecentChallengesByHash(tenantId, purpose, "device_hash", deviceHash, since);
    }

    private List<VerificationChallenge> findRecentChallengesByHash(
            Long tenantId,
            VerificationPurpose purpose,
            String hashColumn,
            String hash,
            Instant since
    ) {
        if (tenantId == null || purpose == null || hash == null || hash.isBlank() || since == null) {
            return List.of();
        }
        return challengeMapper.selectList(Wrappers.<VerificationChallengeEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("purpose", purpose.value())
                        .eq(hashColumn, hash.trim())
                        .ge("created_at", since)
                        .orderByDesc("created_at")
                        .orderByDesc("id"))
                .stream()
                .map(VerificationEntityConverter::toChallenge)
                .toList();
    }

}
