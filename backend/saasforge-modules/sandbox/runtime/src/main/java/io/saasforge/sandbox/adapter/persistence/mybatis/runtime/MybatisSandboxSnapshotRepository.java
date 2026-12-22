package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxSnapshotRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxSnapshotRepository implements SandboxSnapshotRepository {

    private final SandboxSnapshotMapper mapper;
    private final SandboxSnapshotEntityConverter converter;

    public MybatisSandboxSnapshotRepository(SandboxSnapshotMapper mapper, SandboxSnapshotEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(SandboxSnapshotRecord snapshot) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(snapshot, "snapshot must not be null")));
    }

    @Override
    public Optional<SandboxSnapshotRecord> findById(SandboxRuntimeScope scope, Long id) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Optional.ofNullable(mapper.selectOne(Wrappers.query(new SandboxSnapshotEntity())
                        .eq("tenant_id", requiredScope.tenantId())
                        .eq("source_app_id", requiredScope.sourceAppId())
                        .eq("id", requirePositive(id, "id"))))
                .map(converter::toRecord);
    }

    @Override
    public boolean updateIfVersionMatches(SandboxSnapshotRecord next, long expectedVersionNo) {
        SandboxSnapshotRecord record = Objects.requireNonNull(next, "next must not be null");
        UpdateWrapper<SandboxSnapshotEntity> update = Wrappers.update(new SandboxSnapshotEntity())
                .eq("tenant_id", record.scope().tenantId())
                .eq("source_app_id", record.scope().sourceAppId())
                .eq("id", record.id())
                .eq("version_no", requireNonNegative(expectedVersionNo, "expectedVersionNo"));
        SandboxSnapshotEntity entity = converter.toEntity(record);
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
}
