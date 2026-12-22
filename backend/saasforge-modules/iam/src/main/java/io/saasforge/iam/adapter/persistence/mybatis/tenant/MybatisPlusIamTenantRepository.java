package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamTenantCandidatePage;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class MybatisPlusIamTenantRepository implements IamTenantRepository {

    private final IamTenantMapper mapper;
    private final IamTenantEntityConverter converter;

    public MybatisPlusIamTenantRepository(IamTenantMapper mapper) {
        this(mapper, new IamTenantEntityConverter());
    }

    public MybatisPlusIamTenantRepository(IamTenantMapper mapper, IamTenantEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(IamTenant tenant) {
        MybatisPlusRepositorySupport.upsertById(mapper, converter.toEntity(tenant));
    }

    @Override
    public Optional<IamTenant> findById(Long tenantId) {
        if (tenantId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectById(tenantId)).map(converter::toDomain);
    }

    @Override
    public Optional<IamTenant> findByCode(String tenantCode) {
        if (tenantCode == null || tenantCode.isBlank()) {
            return Optional.empty();
        }
        return mapper.selectList(Wrappers.lambdaQuery(IamTenantEntity.class)
                        .eq(IamTenantEntity::getTenantCode, tenantCode))
                .stream()
                .findFirst()
                .map(converter::toDomain);
    }

    @Override
    public List<IamTenant> findActiveForUserApp(Long userId, Long appId) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        return mapper.selectActiveForUserApp(userId, appId).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<IamTenant> findAll() {
        return mapper.selectList(Wrappers.lambdaQuery(IamTenantEntity.class)
                        .orderByAsc(IamTenantEntity::getTenantCode))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public void delete(Long tenantId) {
        if (tenantId == null) {
            return;
        }
        mapper.deleteById(tenantId);
    }

    @Override
    public IamTenantCandidatePage pageCandidates(Long appId, String keyword, List<Long> ids, long offset, int limit) {
        Objects.requireNonNull(appId, "appId must not be null");
        long total = mapper.countCandidates(appId, keyword, ids);
        return new IamTenantCandidatePage(total == 0 ? List.of()
                : mapper.findCandidates(appId, keyword, ids, offset, limit), total);
    }

    @Override
    public Set<Long> findActiveTenantIdsByAppId(Long appId) {
        Objects.requireNonNull(appId, "appId must not be null");
        return Set.copyOf(mapper.findActiveTenantIdsByAppId(appId));
    }
}
