package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxOperationResultRecord;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxOperationResultRepository implements SandboxOperationResultRepository {

    private final SandboxOperationResultMapper mapper;
    private final SandboxOperationResultEntityConverter converter;

    public MybatisSandboxOperationResultRepository(
            SandboxOperationResultMapper mapper,
            SandboxOperationResultEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insertIfAbsent(SandboxOperationResultRecord result) {
        mapper.insertIfAbsent(converter.toEntity(
                MybatisPlusIdGenerator.nextId(),
                Objects.requireNonNull(result, "result must not be null")
        ));
    }

    @Override
    public Optional<SandboxOperationResultRecord> findByOperationId(SandboxRuntimeScope scope, Long operationId) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Optional.ofNullable(converter.toRecord(mapper.findByOperationId(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                requirePositive(operationId, "operationId")
        )));
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
