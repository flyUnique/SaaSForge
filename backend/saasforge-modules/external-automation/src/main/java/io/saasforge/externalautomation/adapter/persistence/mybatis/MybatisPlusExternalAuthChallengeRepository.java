package io.saasforge.externalautomation.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;

import java.util.Objects;
import java.util.Optional;
import java.time.Instant;
import java.util.List;

public final class MybatisPlusExternalAuthChallengeRepository implements ExternalAuthChallengeRepository {

    private final ExternalAuthChallengeMapper mapper;
    private final ExternalAutomationEntityConverter converter;

    public MybatisPlusExternalAuthChallengeRepository(ExternalAuthChallengeMapper mapper, ExternalAutomationEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(ExternalAuthChallenge challenge) {
        ExternalAuthChallengeEntity entity = converter.toEntity(Objects.requireNonNull(challenge, "challenge must not be null"));
        ExternalAuthChallengeEntity existing = mapper.selectOne(scope(challenge.sourceAppId(), challenge.tenantId(), challenge.challengeId()));
        if (existing == null) {
            mapper.insert(entity);
            return;
        }
        int updated = mapper.update(entity, scope(challenge.sourceAppId(), challenge.tenantId(), challenge.challengeId())
                .eq(ExternalAuthChallengeEntity::getVersionNo, challenge.versionNo()));
        if (updated != 1) {
            throw new IllegalStateException("external auth challenge was modified concurrently");
        }
    }

    @Override
    public Optional<ExternalAuthChallenge> findByIdForUpdate(Long sourceAppId, Long tenantId, Long challengeId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("EXTERNAL_CHALLENGE_TRANSACTION_REQUIRED");
        return Optional.ofNullable(mapper.selectOne(scope(sourceAppId, tenantId, challengeId).last("FOR UPDATE"))).map(converter::toDomain);
    }

    @Override
    public Optional<ExternalAuthChallenge> findById(Long sourceAppId, Long tenantId, Long challengeId) {
        return Optional.ofNullable(mapper.selectOne(scope(sourceAppId, tenantId, challengeId))).map(converter::toDomain);
    }

    @Override
    public Optional<ExternalAuthChallenge> findActiveByJobId(Long sourceAppId, Long tenantId, Long jobId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ExternalAuthChallengeEntity.class)
                        .eq(ExternalAuthChallengeEntity::getSourceAppId, require(sourceAppId, "sourceAppId"))
                .eq(ExternalAuthChallengeEntity::getTenantId, require(tenantId, "tenantId"))
                        .eq(ExternalAuthChallengeEntity::getJobId, require(jobId, "jobId"))
                        .in(ExternalAuthChallengeEntity::getStatus, ExternalAuthChallengeStatus.PENDING.name(), ExternalAuthChallengeStatus.ANSWERED.name())))
                .map(converter::toDomain);
    }

    @Override
    public int countAttemptsByJobId(Long sourceAppId, Long tenantId, Long jobId) {
        return mapper.selectList(Wrappers.lambdaQuery(ExternalAuthChallengeEntity.class)
                        .eq(ExternalAuthChallengeEntity::getSourceAppId, require(sourceAppId, "sourceAppId"))
                .eq(ExternalAuthChallengeEntity::getTenantId, require(tenantId, "tenantId"))
                        .eq(ExternalAuthChallengeEntity::getJobId, require(jobId, "jobId")))
                .stream()
                .mapToInt(ExternalAuthChallengeEntity::getAttemptCount)
                .sum();
    }

    @Override
    public List<ExternalAuthChallenge> findExpiredActive(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.selectList(Wrappers.lambdaQuery(ExternalAuthChallengeEntity.class)
                        .in(ExternalAuthChallengeEntity::getStatus, ExternalAuthChallengeStatus.PENDING.name(), ExternalAuthChallengeStatus.ANSWERED.name())
                        .le(ExternalAuthChallengeEntity::getExpiresAt, Objects.requireNonNull(now, "now must not be null"))
                        .last("LIMIT " + limit))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<ExternalAuthChallenge> claimExpiredActive(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.claimExpiredActive(Objects.requireNonNull(now, "now must not be null"), limit)
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    private static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ExternalAuthChallengeEntity> scope(Long sourceAppId, Long tenantId, Long challengeId) {
        return Wrappers.lambdaQuery(ExternalAuthChallengeEntity.class)
                .eq(ExternalAuthChallengeEntity::getSourceAppId, require(sourceAppId, "sourceAppId"))
                .eq(ExternalAuthChallengeEntity::getTenantId, require(tenantId, "tenantId"))
                .eq(ExternalAuthChallengeEntity::getChallengeId, require(challengeId, "challengeId"));
    }

    private static Long require(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
