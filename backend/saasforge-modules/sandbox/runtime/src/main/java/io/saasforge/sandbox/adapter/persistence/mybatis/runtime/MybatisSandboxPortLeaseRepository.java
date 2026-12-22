package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxPortLeaseRepository implements SandboxPortLeaseRepository {

    private final SandboxPortLeaseMapper mapper;
    private final SandboxPortLeaseEntityConverter converter;

    public MybatisSandboxPortLeaseRepository(SandboxPortLeaseMapper mapper, SandboxPortLeaseEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(SandboxPortLeaseRecord lease) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(lease, "lease must not be null")));
    }

    @Override
    public Optional<SandboxPortLeaseRecord> findActiveByLeaseId(SandboxRuntimeScope scope, Long sandboxId, String leaseId) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Optional.ofNullable(mapper.selectOne(Wrappers.query(new SandboxPortLeaseEntity())
                        .eq("tenant_id", requiredScope.tenantId())
                        .eq("source_app_id", requiredScope.sourceAppId())
                        .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                        .eq("lease_id", requireText(leaseId, "leaseId"))
                        .isNull("revoked_at")))
                .map(converter::toRecord);
    }

    @Override
    public List<SandboxPortLeaseRecord> findActiveBySessionVersion(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long providerSessionVersion
    ) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return mapper.selectList(Wrappers.query(new SandboxPortLeaseEntity())
                        .eq("tenant_id", requiredScope.tenantId())
                        .eq("source_app_id", requiredScope.sourceAppId())
                        .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                        .eq("provider_session_version", requireNonNegative(providerSessionVersion, "providerSessionVersion"))
                        .isNull("revoked_at"))
                .stream()
                .map(converter::toRecord)
                .toList();
    }

    @Override
    public int revokeActiveBySessionVersion(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long providerSessionVersion,
            Instant revokedAt
    ) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        Instant requiredRevokedAt = Objects.requireNonNull(revokedAt, "revokedAt must not be null");
        SandboxPortLeaseEntity entity = new SandboxPortLeaseEntity();
        entity.revokedAt = requiredRevokedAt;
        entity.updatedAt = requiredRevokedAt;
        UpdateWrapper<SandboxPortLeaseEntity> update = Wrappers.update(new SandboxPortLeaseEntity())
                .eq("tenant_id", requiredScope.tenantId())
                .eq("source_app_id", requiredScope.sourceAppId())
                .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                .eq("provider_session_version", requireNonNegative(providerSessionVersion, "providerSessionVersion"))
                .isNull("revoked_at");
        return mapper.update(entity, update);
    }

    @Override
    public boolean updateIfVersionMatches(SandboxPortLeaseRecord next, long expectedVersionNo) {
        SandboxPortLeaseRecord record = Objects.requireNonNull(next, "next must not be null");
        UpdateWrapper<SandboxPortLeaseEntity> update = Wrappers.update(new SandboxPortLeaseEntity())
                .eq("tenant_id", record.scope().tenantId())
                .eq("source_app_id", record.scope().sourceAppId())
                .eq("id", record.id())
                .eq("version_no", requireNonNegative(expectedVersionNo, "expectedVersionNo"));
        SandboxPortLeaseEntity entity = converter.toEntity(record);
        entity.versionNo = expectedVersionNo + 1;
        return mapper.update(entity, update) == 1;
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
