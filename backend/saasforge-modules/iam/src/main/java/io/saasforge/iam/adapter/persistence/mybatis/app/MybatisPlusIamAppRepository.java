package io.saasforge.iam.adapter.persistence.mybatis.app;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import io.saasforge.iam.port.IamAppRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MybatisPlusIamAppRepository implements IamAppRepository {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_DISABLED = "DISABLED";
    private static final String EMPTY_CONFIG_PAYLOAD = "{}";

    private final IamAppMapper appMapper;
    private final IamTenantAppMapper tenantAppMapper;
    private final IamAppEntityConverter appConverter;
    private final IamTenantAppEntityConverter grantConverter;
    private final Clock clock;

    public MybatisPlusIamAppRepository(IamAppMapper appMapper, IamTenantAppMapper tenantAppMapper) {
        this(appMapper, tenantAppMapper, Clock.systemUTC());
    }

    public MybatisPlusIamAppRepository(
            IamAppMapper appMapper,
            IamTenantAppMapper tenantAppMapper,
            Clock clock
    ) {
        this(
                appMapper,
                tenantAppMapper,
                new IamAppEntityConverter(),
                new IamTenantAppEntityConverter(),
                clock
        );
    }

    public MybatisPlusIamAppRepository(
            IamAppMapper appMapper,
            IamTenantAppMapper tenantAppMapper,
            IamAppEntityConverter appConverter,
            IamTenantAppEntityConverter grantConverter,
            Clock clock
    ) {
        this.appMapper = Objects.requireNonNull(appMapper, "appMapper must not be null");
        this.tenantAppMapper = Objects.requireNonNull(tenantAppMapper, "tenantAppMapper must not be null");
        this.appConverter = Objects.requireNonNull(appConverter, "appConverter must not be null");
        this.grantConverter = Objects.requireNonNull(grantConverter, "grantConverter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public List<IamApp> findActiveApps() {
        return appMapper.selectList(Wrappers.lambdaQuery(IamAppEntity.class)
                        .eq(IamAppEntity::getStatus, STATUS_ACTIVE)
                        .orderByAsc(IamAppEntity::getAppCode))
                .stream()
                .map(appConverter::toDomain)
                .toList();
    }

    @Override
    public List<IamApp> findByIds(Collection<Long> appIds) {
        if (appIds == null || appIds.isEmpty()) {
            return List.of();
        }
        return appMapper.selectList(Wrappers.lambdaQuery(IamAppEntity.class)
                        .in(IamAppEntity::getId, appIds)
                        .orderByAsc(IamAppEntity::getAppCode))
                .stream()
                .map(appConverter::toDomain)
                .toList();
    }

    @Override
    public List<IamTenantAppGrant> findGrantsByTenantId(Long tenantId) {
        if (tenantId == null) {
            return List.of();
        }
        return tenantAppMapper.selectList(Wrappers.lambdaQuery(IamTenantAppEntity.class)
                        .eq(IamTenantAppEntity::getTenantId, tenantId)
                        .orderByAsc(IamTenantAppEntity::getAppId))
                .stream()
                .map(grantConverter::toGrant)
                .toList();
    }

    @Override
    public void replaceGrants(Long tenantId, List<IamTenantAppGrant> grants) {
        if (tenantId == null) {
            return;
        }
        Objects.requireNonNull(grants, "grants must not be null");
        Instant now = clock.instant();
        Map<Long, IamTenantAppEntity> existingByAppId = new LinkedHashMap<>();
        for (IamTenantAppEntity existing : tenantAppMapper.selectList(
                Wrappers.lambdaQuery(IamTenantAppEntity.class)
                        .eq(IamTenantAppEntity::getTenantId, tenantId)
        )) {
            existingByAppId.putIfAbsent(existing.getAppId(), existing);
        }
        for (IamTenantAppGrant grant : grants) {
            if (grant == null || !STATUS_ACTIVE.equals(grant.status()) || grant.appId() == null) {
                continue;
            }
            IamTenantAppEntity current = existingByAppId.remove(grant.appId());
            if (current == null) {
                tenantAppMapper.insert(newActiveGrant(grant, tenantId, now));
                continue;
            }
            current.setStatus(STATUS_ACTIVE);
            current.setDisabledAt(null);
            current.setEnabledAt(now);
            current.setUpdatedAt(now);
            tenantAppMapper.updateById(current);
        }
        for (IamTenantAppEntity leftover : existingByAppId.values()) {
            leftover.setStatus(STATUS_DISABLED);
            leftover.setDisabledAt(now);
            leftover.setUpdatedAt(now);
            tenantAppMapper.updateById(leftover);
        }
    }

    @Override
    public void deleteGrantsByTenantId(Long tenantId) {
        if (tenantId == null) {
            return;
        }
        tenantAppMapper.delete(Wrappers.lambdaQuery(IamTenantAppEntity.class)
                .eq(IamTenantAppEntity::getTenantId, tenantId));
    }

    private static IamTenantAppEntity newActiveGrant(IamTenantAppGrant grant, Long tenantId, Instant now) {
        IamTenantAppEntity entity = new IamTenantAppEntity();
        entity.setId(grant.grantId());
        entity.setTenantId(tenantId);
        entity.setAppId(grant.appId());
        entity.setStatus(STATUS_ACTIVE);
        entity.setConfigPayload(EMPTY_CONFIG_PAYLOAD);
        entity.setEnabledAt(now);
        entity.setDisabledAt(null);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setVersionNo(0L);
        return entity;
    }
}
