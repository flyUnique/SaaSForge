package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiUseCaseRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusAiUseCaseRepository implements AiUseCaseRepository {

    private final AiUseCaseMapper mapper;
    private final AiUseCaseEntityConverter converter;

    public MybatisPlusAiUseCaseRepository(AiUseCaseMapper mapper) {
        this(mapper, new AiUseCaseEntityConverter());
    }

    public MybatisPlusAiUseCaseRepository(AiUseCaseMapper mapper, AiUseCaseEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AiUseCase useCase) {
        AiUseCaseEntity entity = converter.toEntity(useCase);
        if (useCase.versionNo() != 0L || mapper.insert(entity) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("Initial metadata insert failed");
        }
    }

    @Override
    public void update(AiUseCase useCase) {
        AiUseCaseEntity entity = converter.toEntity(useCase);
        if (mapper.update(entity, scopeQuery(useCase.appId(), useCase.tenantId(), useCase.useCaseCode())
                .eq(AiUseCaseEntity::getId, useCase.id())) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("Metadata was modified concurrently");
        }
    }

    @Override
    public Optional<AiUseCase> findEffectiveEnabled(Long appId, Long tenantId, String useCaseCode) {
        // tenant_id is null marks an App-shared metadata row; never fall back across App.
        Long requiredAppId = requireId(appId, "appId");
        Long requiredTenantId = requireId(tenantId, "tenantId");
        String requiredCode = requireText(useCaseCode, "useCaseCode");
        List<AiUseCaseEntity> candidates = mapper.selectRuntimeRows(
                Wrappers.lambdaQuery(AiUseCaseEntity.class)
                        .eq(AiUseCaseEntity::getAppId, requiredAppId)
                        .eq(AiUseCaseEntity::getUseCaseCode, requiredCode)
                        .notExists(qualifiedWithdrawal())
                        .and(query -> query
                                .eq(AiUseCaseEntity::getTenantId, requiredTenantId)
                                .or()
                                .isNull(AiUseCaseEntity::getTenantId))
        );
        Optional<AiUseCaseEntity> tenantRow = candidates.stream()
                .filter(candidate -> requiredTenantId.equals(candidate.getTenantId()))
                .findFirst();
        if (tenantRow.isPresent()) {
            return tenantRow.filter(AiUseCaseEntity::isEnabled).map(converter::toDomain);
        }
        return candidates.stream()
                .filter(candidate -> candidate.getTenantId() == null)
                .filter(AiUseCaseEntity::isEnabled)
                .findFirst()
                .map(converter::toDomain);
    }

    @Override
    public Optional<AiUseCase> findByScope(Long appId, Long tenantId, String useCaseCode) {
        return Optional.ofNullable(mapper.selectOne(scopeQuery(
                        requireId(appId, "appId"),
                        tenantId,
                        requireText(useCaseCode, "useCaseCode")
                )))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AiUseCase> findByScopeForUpdate(Long appId, Long tenantId, String useCaseCode) {
        return Optional.ofNullable(mapper.selectOne(scopeQuery(requireId(appId, "appId"),
                tenantId == null ? null : requireId(tenantId, "ownerTenantId"), requireText(useCaseCode, "useCaseCode")).last("FOR UPDATE")))
                .map(converter::toDomain);
    }

    @Override
    public List<AiUseCase> listVisible(Long appId, Long tenantId) {
        Long requiredAppId = requireId(appId, "appId");
        Long requiredTenantId = requireId(tenantId, "tenantId");
        return mapper.selectList(
                        Wrappers.lambdaQuery(AiUseCaseEntity.class)
                                .eq(AiUseCaseEntity::getAppId, requiredAppId)
                                .and(query -> query
                                        .eq(AiUseCaseEntity::getTenantId, requiredTenantId)
                                        .or()
                                        .isNull(AiUseCaseEntity::getTenantId))
                                .notExists(qualifiedWithdrawal())
                                .orderByAsc(AiUseCaseEntity::getUseCaseCode)
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public boolean delete(AiUseCase expected) {
        Objects.requireNonNull(expected, "expected must not be null");
        requireId(expected.tenantId(), "tenantId");
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("AI override removal requires an owning transaction");
        mapper.clearWithdrawalForDeletion(expected);
        return mapper.delete(scopeQuery(expected.appId(), expected.tenantId(), expected.useCaseCode())
                .eq(AiUseCaseEntity::getId, expected.id())
                .eq(AiUseCaseEntity::getVersionNo, expected.versionNo())) == 1;
    }

    private static String qualifiedWithdrawal() {
        return "select 1 from ai_prompt_installation_withdrawal w where w.app_id=ai_use_case.app_id "
                + "and w.tenant_id is not distinct from ai_use_case.tenant_id and w.use_case_code=ai_use_case.use_case_code "
                + "and w.use_case_id=ai_use_case.id and w.use_case_counter=ai_use_case.version_no";
    }

    private static LambdaQueryWrapper<AiUseCaseEntity> scopeQuery(Long appId, Long tenantId, String useCaseCode) {
        LambdaQueryWrapper<AiUseCaseEntity> query = Wrappers.lambdaQuery(AiUseCaseEntity.class)
                .eq(AiUseCaseEntity::getAppId, appId)
                .eq(AiUseCaseEntity::getUseCaseCode, useCaseCode);
        if (tenantId == null) {
            query.isNull(AiUseCaseEntity::getTenantId);
        } else {
            query.eq(AiUseCaseEntity::getTenantId, tenantId);
        }
        return query;
    }

    private static Long requireId(Long value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value <= 0) throw new IllegalArgumentException(fieldName + " must be positive");
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
