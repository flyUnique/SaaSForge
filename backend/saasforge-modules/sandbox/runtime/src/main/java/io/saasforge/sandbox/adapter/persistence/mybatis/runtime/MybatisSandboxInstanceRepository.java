package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxInstanceRepository implements SandboxInstanceRepository {

    private final SandboxInstanceMapper mapper;
    private final SandboxInstanceEntityConverter converter;

    public MybatisSandboxInstanceRepository(
            SandboxInstanceMapper mapper,
            SandboxInstanceEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public java.util.Map<SandboxInstanceStatus, Long> countPlatformInstances(String providerCode) {
        return mapper.countPlatformInstances(Objects.requireNonNull(providerCode, "providerCode must not be null"))
                .stream().collect(java.util.stream.Collectors.toMap(
                        SandboxInstanceMapper.PlatformInstanceCount::status, SandboxInstanceMapper.PlatformInstanceCount::instanceCount));
    }

    @Override
    public SandboxCreationIdentity reserveCreation(SandboxCreationIdentity request) {
        Objects.requireNonNull(request, "request must not be null");
        if (mapper.reserveCreation(request) == 1) {
            return request;
        }
        return findCreation(request.scope(), request.idempotencyKey())
                .orElseThrow(() -> new IllegalStateException("creation identity disappeared"));
    }

    @Override
    public Optional<SandboxCreationIdentity> findCreation(SandboxRuntimeScope scope, String idempotencyKey) {
        return Optional.ofNullable(mapper.findCreation(scope, idempotencyKey))
                .map(existing -> new SandboxCreationIdentity(new SandboxRuntimeScope(existing.tenantId, existing.sourceAppId),
                        existing.idempotencyKey, existing.requestDigest, existing.sandboxId, existing.requestedByType,
                        existing.requestedById, existing.executionReference, existing.requestedAt));
    }

    @Override
    public Optional<SandboxInstance> findById(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope).eq("id", requirePositive(id, "id"))))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<SandboxInstance> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
        return Optional.ofNullable(mapper.selectOne(scopedQuery(scope)
                        .eq("id", requirePositive(id, "id"))
                        .last("for update")))
                .map(converter::toAggregate);
    }

    @Override
    public List<SandboxInstance> findExpiredLive(Instant now, int limit) {
        return mapper.selectList(Wrappers.query(new SandboxInstanceEntity())
                        .le("expires_at", Objects.requireNonNull(now, "now must not be null"))
                        .in("status",
                                SandboxInstanceStatus.REQUESTED.name(),
                                SandboxInstanceStatus.PROVISIONING.name(),
                                SandboxInstanceStatus.RUNNING.name(),
                                SandboxInstanceStatus.PAUSING.name(),
                                SandboxInstanceStatus.PAUSED.name(),
                                SandboxInstanceStatus.RESUMING.name(),
                                SandboxInstanceStatus.ROTATING.name(),
                                SandboxInstanceStatus.TERMINATING.name())
                        .apply("(status <> 'TERMINATING' or (exists (select 1 from sandbox_operation o "
                                + "where o.tenant_id = sandbox_instance.tenant_id and o.source_app_id = sandbox_instance.source_app_id "
                                + "and o.sandbox_id = sandbox_instance.id and o.operation_type = 'SANDBOX_KILL' "
                                + "and o.status = 'FAILED' and (o.error_category is null or o.error_category <> 'ACCEPTANCE_UNKNOWN')) "
                                + "and not exists (select 1 from sandbox_operation pending "
                                + "where pending.tenant_id = sandbox_instance.tenant_id and pending.source_app_id = sandbox_instance.source_app_id "
                                + "and pending.sandbox_id = sandbox_instance.id and pending.operation_type = 'SANDBOX_KILL' "
                                + "and (pending.status in ('PENDING','IN_FLIGHT','ACCEPTED','UNKNOWN') "
                                + "or (pending.status = 'FAILED' and pending.error_category = 'ACCEPTANCE_UNKNOWN')))))")
                        .orderByAsc("expires_at")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public List<SandboxInstance> findPhysicalSessionsDue(Instant now, Instant renewBefore, int limit) {
        Instant requiredNow = Objects.requireNonNull(now, "now must not be null");
        Instant requiredRenewBefore = Objects.requireNonNull(renewBefore, "renewBefore must not be null");
        if (!requiredRenewBefore.isAfter(requiredNow)) {
            throw new IllegalArgumentException("renewBefore must be after now");
        }
        return mapper.selectList(Wrappers.query(new SandboxInstanceEntity())
                        .isNotNull("provider_session_expires_at")
                        .le("provider_session_expires_at", requiredRenewBefore)
                        .gt("expires_at", requiredNow)
                        .apply("expires_at > provider_session_expires_at")
                        .in("status", SandboxInstanceStatus.RUNNING.name(), SandboxInstanceStatus.PAUSED.name())
                        .orderByAsc("provider_session_expires_at")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public List<SandboxInstance> findPage(
            SandboxRuntimeScope scope,
            SandboxInstanceStatus status,
            String providerCode,
            String ownerType,
            String ownerRef,
            Instant createdBefore,
            Long idBefore,
            int limit
    ) {
        QueryWrapper<SandboxInstanceEntity> query = scopedQuery(scope);
        if (status != null) {
            query.eq("status", status.name());
        }
        if (providerCode != null && !providerCode.isBlank()) {
            query.eq("provider_code", providerCode);
        }
        if (ownerType != null && !ownerType.isBlank()) {
            query.eq("owner_type", ownerType);
        }
        if (ownerRef != null && !ownerRef.isBlank()) {
            query.eq("owner_ref", ownerRef);
        }
        if ((createdBefore == null) != (idBefore == null)) {
            throw new IllegalArgumentException("createdBefore and idBefore must be supplied together");
        }
        if (createdBefore != null) {
            query.and(cursor -> cursor.lt("created_at", createdBefore)
                    .or()
                    .eq("created_at", createdBefore)
                    .lt("id", requirePositive(idBefore, "idBefore")));
        }
        return mapper.selectList(query.orderByDesc("created_at")
                        .orderByDesc("id")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public void insert(SandboxInstance aggregate) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(aggregate, "aggregate must not be null")));
    }

    @Override
    public boolean updateIfVersionMatches(SandboxInstance next, long expectedVersionNo) {
        SandboxInstance aggregate = Objects.requireNonNull(next, "next must not be null");
        SandboxInstanceEntity entity = converter.toEntity(aggregate);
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
    public boolean updateProviderSessionIfMatches(
            SandboxInstance next,
            long expectedVersionNo,
            long expectedFencingToken,
            long expectedProviderSessionVersion,
            String expectedProviderSessionDigest
    ) {
        SandboxInstance aggregate = Objects.requireNonNull(next, "next must not be null");
        SandboxInstanceEntity entity = converter.toEntity(aggregate);
        entity.versionNo = requireNonNegative(expectedVersionNo, "expectedVersionNo") + 1;
        UpdateWrapper<SandboxInstanceEntity> update = scopedUpdate(aggregate.scope())
                .set("provider_session_format", entity.providerSessionFormat)
                .set("provider_session_digest", entity.providerSessionDigest)
                .set("provider_session_payload", entity.providerSessionPayload)
                .set("provider_session_version", entity.providerSessionVersion)
                .set("provider_session_fencing_token", entity.providerSessionFencingToken)
                .eq("id", aggregate.id())
                .eq("version_no", expectedVersionNo)
                .eq("fencing_token", requireNonNegative(expectedFencingToken, "expectedFencingToken"))
                .eq("provider_session_version", requireNonNegative(
                        expectedProviderSessionVersion,
                        "expectedProviderSessionVersion"
                ));
        if (expectedProviderSessionDigest == null) {
            update.isNull("provider_session_digest");
        } else {
            update.eq("provider_session_digest", requireDigest(
                    expectedProviderSessionDigest,
                    "expectedProviderSessionDigest"
            ));
        }
        boolean updated = mapper.update(entity, update) == 1;
        if (updated) {
            aggregate.assignVersionNo(expectedVersionNo + 1);
        }
        return updated;
    }

    private static QueryWrapper<SandboxInstanceEntity> scopedQuery(SandboxRuntimeScope scope) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Wrappers.query(new SandboxInstanceEntity())
                .eq("tenant_id", requiredScope.tenantId())
                .eq("source_app_id", requiredScope.sourceAppId());
    }

    private static UpdateWrapper<SandboxInstanceEntity> scopedUpdate(SandboxRuntimeScope scope) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Wrappers.update(new SandboxInstanceEntity())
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

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
