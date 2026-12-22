package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProcessRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxProcessRepository implements SandboxProcessRepository {

    private final SandboxProcessMapper mapper;
    private final SandboxProcessEntityConverter converter;

    public MybatisSandboxProcessRepository(SandboxProcessMapper mapper, SandboxProcessEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Optional<SandboxProcess> findById(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope).eq("id", requirePositive(id, "id"))))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<SandboxProcess> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope)
                        .eq("id", requirePositive(id, "id"))
                        .last("for update")))
                .map(converter::toAggregate);
    }

    @Override
    public List<SandboxProcess> findBySandboxId(SandboxRuntimeScope scope, Long sandboxId, int limit) {
        return mapper.selectList(scopedQuery(scope)
                        .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                        .orderByAsc("created_at")
                        .orderByAsc("id")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public void insert(SandboxProcess aggregate) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(aggregate, "aggregate must not be null")));
    }

    @Override
    public List<SandboxProcess> findPageBySandboxId(
            SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
        QueryWrapper<SandboxProcessEntity> query = scopedQuery(scope)
                .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"));
        if (beforeId != null) {
            query.lt("id", requirePositive(beforeId, "beforeId"));
        }
        return mapper.selectList(query.orderByDesc("id").last("limit " + requirePositive(limit, "limit")))
                .stream().map(converter::toAggregate).toList();
    }

    @Override
    public boolean updateIfVersionMatches(SandboxProcess next, long expectedVersionNo) {
        SandboxProcess aggregate = Objects.requireNonNull(next, "next must not be null");
        SandboxProcessEntity entity = converter.toEntity(aggregate);
        entity.versionNo = expectedVersionNo + 1;
        boolean updated = mapper.update(entity, scopedUpdate(aggregate.scope())
                .eq("id", aggregate.id())
                .eq("version_no", requireNonNegative(expectedVersionNo, "expectedVersionNo"))) == 1;
        if (updated) {
            aggregate.assignVersionNo(expectedVersionNo + 1);
        }
        return updated;
    }

    private static QueryWrapper<SandboxProcessEntity> scopedQuery(SandboxRuntimeScope scope) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Wrappers.query(new SandboxProcessEntity())
                .eq("tenant_id", requiredScope.tenantId())
                .eq("source_app_id", requiredScope.sourceAppId());
    }

    private static UpdateWrapper<SandboxProcessEntity> scopedUpdate(SandboxRuntimeScope scope) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Wrappers.update(new SandboxProcessEntity())
                .eq("tenant_id", requiredScope.tenantId())
                .eq("source_app_id", requiredScope.sourceAppId());
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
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
