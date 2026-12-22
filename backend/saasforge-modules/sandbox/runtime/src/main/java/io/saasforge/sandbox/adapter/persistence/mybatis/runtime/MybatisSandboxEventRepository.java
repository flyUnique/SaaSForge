package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxEventRepository implements SandboxEventRepository {

    private final SandboxEventMapper mapper;
    private final SandboxEventEntityConverter converter;

    public MybatisSandboxEventRepository(SandboxEventMapper mapper, SandboxEventEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(SandboxEventRecord event) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(event, "event must not be null")));
    }

    @Override
    public Optional<SandboxEventRecord> findBySequence(SandboxRuntimeScope scope, Long sandboxId, long sequence) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Optional.ofNullable(mapper.selectOne(Wrappers.query(new SandboxEventEntity())
                        .eq("tenant_id", requiredScope.tenantId())
                        .eq("source_app_id", requiredScope.sourceAppId())
                        .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                        .eq("sequence_no", requirePositive(sequence, "sequence"))))
                .map(converter::toRecord);
    }

    @Override
    public List<SandboxEventRecord> findBySandboxIdAfterSequence(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long afterSequence,
            int limit
    ) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return mapper.selectList(Wrappers.query(new SandboxEventEntity())
                        .eq("tenant_id", requiredScope.tenantId())
                        .eq("source_app_id", requiredScope.sourceAppId())
                        .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                        .gt("sequence_no", requireNonNegative(afterSequence, "afterSequence"))
                        .orderByAsc("sequence_no")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(converter::toRecord)
                .toList();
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

    private static long requirePositive(long value, String name) {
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
