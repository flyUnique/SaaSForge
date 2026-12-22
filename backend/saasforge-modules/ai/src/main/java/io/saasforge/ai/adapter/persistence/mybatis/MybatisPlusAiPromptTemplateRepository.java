package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.port.AiPromptTemplateRepository;

import java.util.List;
import java.util.function.Supplier;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusAiPromptTemplateRepository implements AiPromptTemplateRepository {
    @Override public List<AiPromptTemplate> pageExact(Long appId, Long ownerTenantId, String useCaseCode, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return mapper.selectList(historyQuery(appId, ownerTenantId, useCaseCode)
                .orderByDesc(AiPromptTemplateEntity::getTemplateVersion, AiPromptTemplateEntity::getId)
                .last("limit " + limit + " offset " + offset)).stream().map(converter::toDomain).toList();
    }
    @Override public long countExact(Long appId, Long ownerTenantId, String useCaseCode) {
        return mapper.selectCount(historyQuery(appId, ownerTenantId, useCaseCode));
    }
    @Override public Optional<AiPromptTemplate> findExactById(Long appId, Long ownerTenantId, String useCaseCode, Long versionId) {
        return Optional.ofNullable(mapper.selectOne(historyQuery(appId, ownerTenantId, useCaseCode)
                .eq(AiPromptTemplateEntity::getId, requireId(versionId, "versionId")))).map(converter::toDomain);
    }
    private static LambdaQueryWrapper<AiPromptTemplateEntity> historyQuery(Long appId, Long tenantId, String code) {
        if (tenantId != null) requireId(tenantId, "ownerTenantId");
        return scopeQuery(requireId(appId, "appId"), tenantId, requireText(code, "useCaseCode"));
    }


    private final NativeMetadataContentCache contentCache;
    private final AiPromptTemplateMapper mapper;
    private final AiPromptTemplateEntityConverter converter;

    public MybatisPlusAiPromptTemplateRepository(AiPromptTemplateMapper mapper) {
        this(mapper, new AiPromptTemplateEntityConverter());
    }

    public MybatisPlusAiPromptTemplateRepository(AiPromptTemplateMapper mapper, AiPromptTemplateEntityConverter converter) {
        this(mapper, converter, null);
    }

    public MybatisPlusAiPromptTemplateRepository(AiPromptTemplateMapper mapper, AiPromptTemplateEntityConverter converter, NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AiPromptTemplate template) {
        AiPromptTemplateEntity entity = converter.toEntity(template);
        if (template.versionNo() != 0L || mapper.insert(entity) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("Initial metadata insert failed");
        }
    }

    @Override
    public void update(AiPromptTemplate template) {
        AiPromptTemplateEntity entity = converter.toEntity(template);
        if (mapper.update(entity, scopeQuery(template.appId(), template.tenantId(), template.useCaseCode())
                .eq(AiPromptTemplateEntity::getId, template.id())) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("Metadata was modified concurrently");
        }
    }

    @Override
    public Optional<AiPromptTemplate> findEffectiveActive(Long appId, Long tenantId, String useCaseCode, int templateVersion) {
        if (templateVersion < 1) {
            throw new IllegalArgumentException("templateVersion must be at least 1");
        }
        return read(appId, () -> effectiveQuery(appId, tenantId, useCaseCode, templateVersion));
    }

    private Optional<AiPromptTemplate> read(Long appId, Supplier<LambdaQueryWrapper<AiPromptTemplateEntity>> selector) {
        var row = contentCache == null ? mapper.selectRuntimeRow(selector.get()) : contentCache.read(
                AiPromptContentDefinition.DEFINITION, CacheDataScope.app(appId), () -> mapper.selectRuntimeRow(selector.get()),
                () -> mapper.selectRuntimeRow(selector.get().select(AiPromptTemplateEntity.class,
                        field -> !AiPromptContentDefinition.DEFINITION.columns().contains(field.getColumn()))), mapper::selectExactContent);
        return Optional.ofNullable(row).map(converter::toDomain);
    }

    private LambdaQueryWrapper<AiPromptTemplateEntity> effectiveQuery(Long appId, Long tenantId, String useCaseCode, int templateVersion) {
        return Wrappers.lambdaQuery(AiPromptTemplateEntity.class)
                .eq(AiPromptTemplateEntity::getAppId, requireId(appId, "appId"))
                .and(query -> query.eq(AiPromptTemplateEntity::getTenantId, requireId(tenantId, "tenantId"))
                        .or().isNull(AiPromptTemplateEntity::getTenantId))
                .eq(AiPromptTemplateEntity::getUseCaseCode, requireText(useCaseCode, "useCaseCode"))
                .eq(AiPromptTemplateEntity::getTemplateVersion, templateVersion)
                .eq(AiPromptTemplateEntity::getStatus, AiPromptTemplate.Status.ACTIVE.name())
                .last("ORDER BY CASE WHEN tenant_id = " + tenantId + " THEN 0 WHEN tenant_id is null THEN 1 ELSE 2 END, id LIMIT 1");
    }

    @Override
    public Optional<AiPromptTemplate> findByScope(Long appId, Long tenantId, String useCaseCode, int templateVersion) {
        if (templateVersion < 1) {
            throw new IllegalArgumentException("templateVersion must be at least 1");
        }
        return Optional.ofNullable(mapper.selectOne(scopeQuery(
                        requireId(appId, "appId"),
                        tenantId,
                        requireText(useCaseCode, "useCaseCode")
                ).eq(AiPromptTemplateEntity::getTemplateVersion, templateVersion)))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AiPromptTemplate> findActiveByScope(Long appId, Long tenantId, String useCaseCode) {
        return Optional.ofNullable(mapper.selectOne(scopeQuery(
                        requireId(appId, "appId"),
                        tenantId,
                        requireText(useCaseCode, "useCaseCode")
                ).eq(AiPromptTemplateEntity::getStatus, AiPromptTemplate.Status.ACTIVE.name())))
                .map(converter::toDomain);
    }

    @Override
    public List<AiPromptTemplate> listVisible(Long appId, Long tenantId, String useCaseCode) {
        Long requiredAppId = requireId(appId, "appId");
        Long requiredTenantId = requireId(tenantId, "tenantId");
        String requiredCode = requireText(useCaseCode, "useCaseCode");
        return mapper.selectList(
                        Wrappers.lambdaQuery(AiPromptTemplateEntity.class)
                                .eq(AiPromptTemplateEntity::getAppId, requiredAppId)
                                .eq(AiPromptTemplateEntity::getUseCaseCode, requiredCode)
                                .and(query -> query
                                        .eq(AiPromptTemplateEntity::getTenantId, requiredTenantId)
                                        .or()
                                        .isNull(AiPromptTemplateEntity::getTenantId))
                                .orderByDesc(AiPromptTemplateEntity::getTemplateVersion)
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public int deleteDraftsByScope(Long appId, Long tenantId, String useCaseCode) {
        return mapper.delete(scopeQuery(
                requireId(appId, "appId"),
                requireId(tenantId, "tenantId"),
                requireText(useCaseCode, "useCaseCode")
        ).eq(AiPromptTemplateEntity::getStatus,AiPromptTemplate.Status.DRAFT.name()));
    }

    private static LambdaQueryWrapper<AiPromptTemplateEntity> scopeQuery(Long appId, Long tenantId, String useCaseCode) {
        LambdaQueryWrapper<AiPromptTemplateEntity> query = Wrappers.lambdaQuery(AiPromptTemplateEntity.class)
                .eq(AiPromptTemplateEntity::getAppId, appId)
                .eq(AiPromptTemplateEntity::getUseCaseCode, useCaseCode);
        if (tenantId == null) {
            query.isNull(AiPromptTemplateEntity::getTenantId);
        } else {
            query.eq(AiPromptTemplateEntity::getTenantId, tenantId);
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
