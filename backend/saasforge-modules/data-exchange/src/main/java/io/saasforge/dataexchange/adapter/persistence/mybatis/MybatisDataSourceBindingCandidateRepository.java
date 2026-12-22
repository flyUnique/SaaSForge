package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository;
import java.util.List;
import java.util.Objects;

public final class MybatisDataSourceBindingCandidateRepository implements DataSourceBindingCandidateRepository {
    private final DataSourceConfigurationRevisionMapper mapper;
    public MybatisDataSourceBindingCandidateRepository(DataSourceConfigurationRevisionMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }
    @Override
    public List<Candidate> page(io.saasforge.metadata.installation.NativeMetadataOwner resourceOwner,
            Long authorizationTenantId, int offset, int limit, String search) {
        if (resourceOwner == null || resourceOwner.scope().equals(MetadataScope.GLOBAL) || authorizationTenantId == null
                || authorizationTenantId <= 0 || offset < 0 || limit < 1 || limit > 100)
            throw new IllegalArgumentException("invalid scoped candidate page");
        if (search == null || search.length() > 256) throw new IllegalArgumentException("invalid candidate search");
        return mapper.selectBindingCandidates(resourceOwner.appId(), resourceOwner.scope().name(), resourceOwner.tenantId(),
                resourceOwner.tenantId() == null ? authorizationTenantId : resourceOwner.tenantId(), offset, limit, search);
    }
}
