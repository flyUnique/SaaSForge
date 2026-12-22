package io.saasforge.iam.adapter.persistence.mybatis.app;

import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.security.TenantContext;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class MybatisPlusIamAppClientRepository implements IamAppClientRepository {

    private final IamAppClientMapper appClientMapper;
    private final IamTenantAppMapper tenantAppMapper;
    private final IamAppClientEntityConverter converter;

    public MybatisPlusIamAppClientRepository(
            IamAppClientMapper appClientMapper,
            IamTenantAppMapper tenantAppMapper
    ) {
        this(appClientMapper, tenantAppMapper, new IamAppClientEntityConverter());
    }

    public MybatisPlusIamAppClientRepository(
            IamAppClientMapper appClientMapper,
            IamTenantAppMapper tenantAppMapper,
            IamAppClientEntityConverter converter
    ) {
        this.appClientMapper = Objects.requireNonNull(appClientMapper, "appClientMapper must not be null");
        this.tenantAppMapper = Objects.requireNonNull(tenantAppMapper, "tenantAppMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Optional<IamAppClient> findByClientCode(String clientCode) {
        if (clientCode == null || clientCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(appClientMapper.selectByClientCode(clientCode.trim()))
                .map(converter::toDomain);
    }

    @Override
    public boolean isTenantAppActive(Long tenantId, Long appId) {
        if (tenantId == null || appId == null) {
            return false;
        }
        return tenantAppMapper.countActiveByTenantIdAndAppId(tenantId, appId) > 0;
    }

    @Override
    public List<TenantContext> filterTenantsWithActiveApp(List<TenantContext> tenants, Long appId) {
        if (tenants == null || tenants.isEmpty() || appId == null) {
            return List.of();
        }
        List<Long> tenantIds = tenants.stream().map(TenantContext::tenantId).toList();
        Set<Long> activeTenantIds = Set.copyOf(tenantAppMapper.selectActiveTenantIdsByAppId(appId, tenantIds));
        return tenants.stream()
                .filter(tenant -> activeTenantIds.contains(tenant.tenantId()))
                .toList();
    }
}
