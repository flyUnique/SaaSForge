package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.port.IamUserTenantRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusIamUserTenantRepository implements IamUserTenantRepository {

    private final IamUserTenantMapper mapper;
    private final IamUserTenantEntityConverter converter;

    public MybatisPlusIamUserTenantRepository(IamUserTenantMapper mapper) {
        this(mapper, new IamUserTenantEntityConverter());
    }

    public MybatisPlusIamUserTenantRepository(
            IamUserTenantMapper mapper,
            IamUserTenantEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(IamUserTenant membership) {
        MybatisPlusRepositorySupport.upsertById(mapper, converter.toEntity(membership));
    }

    @Override
    public List<IamUserTenant> findByUserId(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return findByQuery(Wrappers.lambdaQuery(IamUserTenantEntity.class)
                .eq(IamUserTenantEntity::getUserId, userId)
                .orderByAsc(IamUserTenantEntity::getTenantId));
    }

    @Override
    public List<IamUserTenant> findActiveByUserId(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return findByQuery(Wrappers.lambdaQuery(IamUserTenantEntity.class)
                .eq(IamUserTenantEntity::getUserId, userId)
                .eq(IamUserTenantEntity::getStatus, IamUserTenantStatus.ACTIVE.name())
                .orderByAsc(IamUserTenantEntity::getTenantId));
    }

    @Override
    public Optional<IamUserTenant> findActive(Long userId, Long tenantId) {
        if (userId == null || tenantId == null) {
            return Optional.empty();
        }
        return mapper.selectList(Wrappers.lambdaQuery(IamUserTenantEntity.class)
                        .eq(IamUserTenantEntity::getUserId, userId)
                        .eq(IamUserTenantEntity::getTenantId, tenantId)
                        .eq(IamUserTenantEntity::getStatus, IamUserTenantStatus.ACTIVE.name()))
                .stream()
                .findFirst()
                .map(converter::toDomain);
    }

    @Override
    public Optional<IamUserTenant> find(Long userId, Long tenantId) {
        if (userId == null || tenantId == null) {
            return Optional.empty();
        }
        return mapper.selectList(Wrappers.lambdaQuery(IamUserTenantEntity.class)
                        .eq(IamUserTenantEntity::getUserId, userId)
                        .eq(IamUserTenantEntity::getTenantId, tenantId))
                .stream()
                .findFirst()
                .map(converter::toDomain);
    }

    @Override
    public List<IamUserTenant> findByTenantId(Long tenantId) {
        if (tenantId == null) {
            return List.of();
        }
        return findByQuery(Wrappers.lambdaQuery(IamUserTenantEntity.class)
                .eq(IamUserTenantEntity::getTenantId, tenantId)
                .orderByAsc(IamUserTenantEntity::getUserId));
    }

    @Override
    public void deleteByTenantId(Long tenantId) {
        if (tenantId == null) {
            return;
        }
        mapper.delete(Wrappers.lambdaQuery(IamUserTenantEntity.class)
                .eq(IamUserTenantEntity::getTenantId, tenantId));
    }

    private List<IamUserTenant> findByQuery(LambdaQueryWrapper<IamUserTenantEntity> query) {
        return mapper.selectList(query).stream()
                .map(converter::toDomain)
                .toList();
    }
}
