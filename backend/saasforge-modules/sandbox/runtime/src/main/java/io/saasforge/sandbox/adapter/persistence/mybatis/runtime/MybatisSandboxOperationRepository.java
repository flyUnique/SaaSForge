package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.port.SandboxOperationRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxOperationRepository implements SandboxOperationRepository {

    private final SandboxOperationMapper mapper;
    private final SandboxOperationEntityConverter converter;

    public MybatisSandboxOperationRepository(SandboxOperationMapper mapper, SandboxOperationEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Optional<SandboxOperation> findLatestByType(SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope).eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                .eq("operation_type", Objects.requireNonNull(type).name()).orderByDesc("id").last("limit 1")))
                .map(converter::toAggregate);
    }

    @Override
    public boolean existsUnresolvedByType(SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
        return mapper.selectCount(scopedQuery(scope).eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                .eq("operation_type", Objects.requireNonNull(type, "type must not be null").name())
                .and(query -> query.in("status", "PENDING", "IN_FLIGHT", "ACCEPTED", "UNKNOWN")
                        .or(failed -> failed.eq("status", "FAILED").eq("error_category", "ACCEPTANCE_UNKNOWN")))) > 0;
    }

    @Override
    public boolean existsDefinitiveFailureByType(SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
        return mapper.selectCount(scopedQuery(scope).eq("sandbox_id", requirePositive(sandboxId, "sandboxId"))
                .eq("operation_type", Objects.requireNonNull(type, "type must not be null").name())
                .eq("status", "FAILED")
                .and(query -> query.isNull("error_category").or().ne("error_category", "ACCEPTANCE_UNKNOWN"))) > 0;
    }

    @Override
    public Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope).eq("id", requirePositive(id, "id"))))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope)
                        .eq("id", requirePositive(id, "id"))
                        .last("for update")))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<SandboxOperation> findByIdempotencyKey(SandboxRuntimeScope scope, Long instanceId, String key) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope)
                        .eq("sandbox_id", requirePositive(instanceId, "instanceId"))
                        .eq("idempotency_key", requireText(key, "key"))))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope)
                        .select("request_json")
                        .eq("id", requirePositive(id, "id"))))
                .map(entity -> entity.requestJson);
    }

    @Override
    public List<SandboxOperation> findUnknown(int limit) {
        return mapper.selectList(Wrappers.query(new SandboxOperationEntity())
                        .eq("status", SandboxOperationStatus.UNKNOWN.name())
                        .not(unobservable -> unobservable.eq("operation_type", SandboxOperationType.FILE_WRITE.name())
                                .eq("provider_effect_phase", SandboxProviderEffectPhase.DATA_PLANE_PENDING.name())
                                .and(origin -> origin
                                        .nested(reason -> reason.isNotNull("request_reason")
                                                .eq("request_reason", SandboxInlineInputOrigin.REASON))
                                        .or(reference -> reference.isNotNull("request_execution_reference")
                                                .likeRight("request_execution_reference", SandboxInlineInputOrigin.REFERENCE_PREFIX))))
                        .orderByAsc("updated_at")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public List<SandboxOperation> findPageBySandboxId(
            SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
        QueryWrapper<SandboxOperationEntity> query = scopedQuery(scope)
                .eq("sandbox_id", requirePositive(sandboxId, "sandboxId"));
        if (beforeId != null) {
            query.lt("id", requirePositive(beforeId, "beforeId"));
        }
        return mapper.selectList(query.orderByDesc("id").last("limit " + requirePositive(limit, "limit")))
                .stream().map(converter::toAggregate).toList();
    }

    @Override
    public void insert(SandboxOperation aggregate, String requestJson) {
        mapper.insert(converter.toEntity(
                Objects.requireNonNull(aggregate, "aggregate must not be null"),
                requireText(requestJson, "requestJson")
        ));
    }

    @Override
    public boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo) {
        SandboxOperation aggregate = Objects.requireNonNull(next, "next must not be null");
        SandboxOperationEntity entity = converter.toEntity(aggregate);
        entity.versionNo = expectedVersionNo + 1;
        boolean updated = mapper.update(entity, scopedUpdate(aggregate.scope())
                .eq("id", aggregate.id())
                .eq("version_no", requireNonNegative(expectedVersionNo, "expectedVersionNo"))) == 1;
        if (updated) {
            aggregate.assignVersionNo(expectedVersionNo + 1);
        }
        return updated;
    }

    @Override
    public boolean advanceProviderEffect(
            SandboxRuntimeScope scope,
            Long operationId,
            long expectedEffectVersion,
            SandboxProviderEffectPhase expectedPhase,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest,
            Instant now
    ) {
        SandboxProviderEffectPhase requiredExpected = Objects.requireNonNull(
                expectedPhase,
                "expectedPhase must not be null"
        );
        SandboxProviderEffectPhase requiredNext = Objects.requireNonNull(nextPhase, "nextPhase must not be null");
        if (!requiredExpected.canAdvanceTo(requiredNext)) {
            throw new IllegalArgumentException("invalid provider effect transition: "
                    + requiredExpected + " -> " + requiredNext);
        }
        if (providerReferenceDigest != null
                && !providerReferenceDigest.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("providerReferenceDigest must be a sha256 digest");
        }
        UpdateWrapper<SandboxOperationEntity> update = scopedUpdate(scope)
                .set("provider_effect_phase", requiredNext.name())
                .set("provider_effect_reference_digest", providerReferenceDigest)
                .set("provider_effect_version", requireNonNegative(expectedEffectVersion, "expectedEffectVersion") + 1)
                .set("updated_at", Objects.requireNonNull(now, "now must not be null"));
        if (requiredNext == SandboxProviderEffectPhase.RECONCILING) {
            update.setSql("""
                    first_recovery_effect=case when first_recovery_effect is null and status='UNKNOWN' and version_no=2
                        then jsonb_build_object('phase',provider_effect_phase,'version',provider_effect_version,
                            'referenceDigest',provider_effect_reference_digest) else first_recovery_effect end
                    """);
        }
        return mapper.update(null, update
                .eq("id", requirePositive(operationId, "operationId"))
                .eq("provider_effect_version", expectedEffectVersion)
                .eq("provider_effect_phase", requiredExpected.name())) == 1;
    }

    private static QueryWrapper<SandboxOperationEntity> scopedQuery(SandboxRuntimeScope scope) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Wrappers.query(new SandboxOperationEntity())
                .eq("tenant_id", requiredScope.tenantId())
                .eq("source_app_id", requiredScope.sourceAppId());
    }

    private static UpdateWrapper<SandboxOperationEntity> scopedUpdate(SandboxRuntimeScope scope) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Wrappers.update(new SandboxOperationEntity())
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

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
