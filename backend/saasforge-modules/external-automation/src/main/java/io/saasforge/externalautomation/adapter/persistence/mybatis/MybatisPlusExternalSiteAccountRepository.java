package io.saasforge.externalautomation.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusExternalSiteAccountRepository implements ExternalSiteAccountRepository {

    private final ExternalSiteAccountMapper mapper;
    private final ExternalAutomationEntityConverter converter;

    public MybatisPlusExternalSiteAccountRepository(ExternalSiteAccountMapper mapper, ExternalAutomationEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(ExternalSiteAccount account) {
        ExternalSiteAccountEntity entity = converter.toEntity(Objects.requireNonNull(account, "account must not be null"));
        ExternalSiteAccountEntity existing = mapper.selectOne(scope(account.appId(), account.tenantId(), account.accountId()));
        if (existing == null) {
            mapper.insert(entity);
            return;
        }
        int updated = mapper.update(entity, scope(account.appId(), account.tenantId(), account.accountId())
                .eq(ExternalSiteAccountEntity::getVersionNo, account.versionNo()-1));
        if (updated != 1) {
            throw new IllegalStateException("external site account was modified concurrently");
        }
    }

    @Override
    public Optional<ExternalSiteAccount> findById(Long appId, Long tenantId, Long accountId) {
        return Optional.ofNullable(mapper.selectOne(scope(appId, tenantId, accountId))).map(converter::toDomain);
    }

    @Override public Optional<ExternalSiteAccount> findForUpdate(Long appId,Long tenantId,Long accountId) {
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("EXTERNAL_ACCOUNT_TRANSACTION_REQUIRED");
        return Optional.ofNullable(mapper.selectOne(scope(appId,tenantId,accountId).last("FOR UPDATE"))).map(converter::toDomain);
    }

    @Override
    public ExternalSiteAccountPage findPage(Long appId, Long tenantId, ExternalSiteAccountFilter filter, int offset, int limit) {
        if (offset < 0 || limit < 1) {
            throw new IllegalArgumentException("page offset and limit are invalid");
        }
        ExternalSiteAccountFilter normalizedFilter = Objects.requireNonNullElse(filter, ExternalSiteAccountFilter.empty());
        long pageNo = offset / limit + 1L;
        LambdaQueryWrapper<ExternalSiteAccountEntity> query = Wrappers.lambdaQuery(ExternalSiteAccountEntity.class)
                .eq(ExternalSiteAccountEntity::getAppId, require(appId, "appId"))
                .eq(ExternalSiteAccountEntity::getTenantId, require(tenantId, "tenantId"))
                .orderByDesc(ExternalSiteAccountEntity::getUpdatedAt);
        if (normalizedFilter.owner() != null) {
            query.eq(ExternalSiteAccountEntity::getOwnerType, normalizedFilter.owner().ownerType());
            query.eq(ExternalSiteAccountEntity::getOwnerId, normalizedFilter.owner().ownerId());
        }
        if (normalizedFilter.siteCode() != null) {
            query.eq(ExternalSiteAccountEntity::getSiteCode, normalizedFilter.siteCode());
        }
        Page<ExternalSiteAccountEntity> page = mapper.selectPage(new Page<>(pageNo, limit), query);
        return new ExternalSiteAccountPage(page.getRecords().stream().map(converter::toDomain).toList(), page.getTotal());
    }

    @Override
    public boolean deleteById(Long appId, Long tenantId, Long accountId) {
        return mapper.delete(scope(appId, tenantId, accountId)) == 1;
    }

    private static LambdaQueryWrapper<ExternalSiteAccountEntity> scope(Long appId, Long tenantId, Long accountId) {
        return Wrappers.lambdaQuery(ExternalSiteAccountEntity.class)
                .eq(ExternalSiteAccountEntity::getAppId, require(appId, "appId"))
                .eq(ExternalSiteAccountEntity::getTenantId, require(tenantId, "tenantId"))
                .eq(ExternalSiteAccountEntity::getId, require(accountId, "accountId"));
    }

    private static Long require(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
