package io.saasforge.retention.adapter.persistence.mybatis;

import io.saasforge.retention.application.DataRetentionException;
import io.saasforge.retention.application.RetentionHold;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.application.RetentionHoldRepository;
import io.saasforge.retention.application.RetentionHoldPage;
import io.saasforge.retention.application.RetentionHoldPageQuery;
import io.saasforge.retention.application.RetentionHoldStatus;
import io.saasforge.retention.port.RetentionHoldLookup;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;

public final class MybatisPlusDataRetentionHoldRepository
        implements RetentionHoldRepository, RetentionHoldLookup {

    private final DataRetentionHoldMapper mapper;

    public MybatisPlusDataRetentionHoldRepository(DataRetentionHoldMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public RetentionHold insert(RetentionHold hold) {
        try {
            mapper.insert(toEntity(hold));
            return hold;
        } catch (DuplicateKeyException ex) {
            throw DataRetentionException.holdExists(ex);
        }
    }

    @Override
    public Optional<RetentionHold> findById(Long appId, Long tenantId, Long holdId) {
        return Optional.ofNullable(mapper.findScopedById(appId, tenantId, holdId)).map(this::toDomain);
    }

    @Override
    public Optional<RetentionHold> findById(Long appId, Long holdId) {
        return Optional.ofNullable(mapper.findByAppIdAndId(appId, holdId)).map(this::toDomain);
    }

    @Override
    public RetentionHoldPage page(RetentionHoldPageQuery query) {
        String status = query.status() == null ? null : query.status().name();
        List<RetentionHold> items = mapper.findPage(
                        query.appId(),
                        query.tenantId(),
                        query.targetCode(),
                        status,
                        query.offset(),
                        query.pageSize()
                ).stream()
                .map(this::toDomain)
                .toList();
        long total = mapper.countPage(query.appId(), query.tenantId(), query.targetCode(), status);
        return new RetentionHoldPage(items, total, query.pageNo(), query.pageSize());
    }

    @Override
    public boolean release(Long appId, Long tenantId, Long holdId, Long releasedBy, Instant releasedAt) {
        return mapper.release(appId, tenantId, holdId, releasedBy, releasedAt) == 1;
    }

    @Override
    public Set<Long> heldResourceIds(
            RetentionCleanupContext context,
            String targetCode,
            Set<Long> resourceIds,
            Instant now
    ) {
        if (resourceIds == null || resourceIds.isEmpty()) {
            return Set.of();
        }
        List<DataRetentionHoldEntity> holds = mapper.findActiveHolds(
                context.sourceAppId(),
                context.tenantId(),
                targetCode,
                resourceIds,
                now
        );
        if (holds.stream().anyMatch(hold -> hold.getResourceId() == null)) {
            return Set.copyOf(resourceIds);
        }
        Set<Long> held = new LinkedHashSet<>();
        holds.stream().map(DataRetentionHoldEntity::getResourceId).filter(Objects::nonNull).forEach(held::add);
        return Set.copyOf(held);
    }

    private DataRetentionHoldEntity toEntity(RetentionHold hold) {
        DataRetentionHoldEntity entity = new DataRetentionHoldEntity();
        entity.setId(hold.id());
        entity.setAppId(hold.appId());
        entity.setTenantId(hold.tenantId());
        entity.setTargetCode(hold.targetCode());
        entity.setResourceId(hold.resourceId());
        entity.setReason(hold.reason());
        entity.setStatus(hold.status().name());
        entity.setHoldUntil(hold.holdUntil());
        entity.setCreatedBy(hold.createdBy());
        entity.setCreatedAt(hold.createdAt());
        entity.setReleasedBy(hold.releasedBy());
        entity.setReleasedAt(hold.releasedAt());
        entity.setVersionNo(hold.versionNo());
        return entity;
    }

    private RetentionHold toDomain(DataRetentionHoldEntity entity) {
        return new RetentionHold(
                entity.getId(),
                entity.getAppId(),
                entity.getTenantId(),
                entity.getTargetCode(),
                entity.getResourceId(),
                entity.getReason(),
                RetentionHoldStatus.valueOf(entity.getStatus()),
                entity.getHoldUntil(),
                entity.getCreatedBy(),
                entity.getCreatedAt(),
                entity.getReleasedBy(),
                entity.getReleasedAt(),
                entity.getVersionNo()
        );
    }
}
