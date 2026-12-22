package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecutionStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplate;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import io.saasforge.security.PrincipalType;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusIamTenantAppInitializationRepository implements IamTenantAppInitializationRepository {    @Override public Optional<IamTenantAppInitializationTemplate> findExactTemplate(Long appId, Long templateId) {
        return selectTemplates(templateQuery(appId, templateId)).stream().findFirst().map(this::toTemplate);
    }
    @Override public Optional<IamTenantAppInitializationTemplate> lockExactTemplate(Long appId, Long templateId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Template mutation requires an application transaction");
        }
        return selectTemplates(templateQuery(appId, templateId).last("for update")).stream().findFirst().map(this::toTemplate);
    }
    @Override public List<IamTenantAppInitializationTemplateVersion> pageExactVersions(Long appId, Long templateId, int offset, int limit) {
        requireExactIdentity(appId, templateId);
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return readVersions(appId, templateId, offset, limit).stream().map(this::toVersion).toList();
    }
    @Override public long countExactVersions(Long appId, Long templateId) {
        return versionMapper.selectCount(versionQuery(appId, templateId));
    }
    @Override public Optional<IamTenantAppInitializationTemplateVersion> findExactVersion(Long appId, Long templateId, Long versionId) {
        requireExactIdentity(appId, templateId);
        if (versionId == null || versionId <= 0) throw new IllegalArgumentException("versionId required");
        return Optional.ofNullable(readVersion(appId, templateId, versionId)).map(this::toVersion);
    }
    private static com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<IamTenantAppInitializationTemplateEntity> templateQuery(Long appId, Long templateId) {
        requireExactIdentity(appId, templateId);
        return new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<IamTenantAppInitializationTemplateEntity>().eq("app_id", appId).eq("id", templateId);
    }
    private static com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<IamTenantAppInitializationTemplateVersionEntity> versionQuery(Long appId, Long templateId) {
        requireExactIdentity(appId, templateId);
        return new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<IamTenantAppInitializationTemplateVersionEntity>().eq("app_id", appId).eq("template_id", templateId);
    }
    private static void requireExactIdentity(Long appId, Long templateId) {
        if (appId == null || appId <= 0 || templateId == null || templateId <= 0) throw new IllegalArgumentException("Exact App and template required");
    }


    private static final String ACTIVE_TEMPLATE_STATUS = "ACTIVE";
    private static final TypeReference<List<IamTenantAppInitializationRoleDefinition>> ROLE_LIST_TYPE =
            new TypeReference<>() {
            };
    private static final TypeReference<List<IamTenantAppInitializationDataScopeDefinition>> DATA_SCOPE_LIST_TYPE =
            new TypeReference<>() {
            };
    private static final TypeReference<List<IamTenantAppInitializationRolePermissionGrantDefinition>>
            ROLE_PERMISSION_GRANT_LIST_TYPE = new TypeReference<>() {
            };
    private static final TypeReference<List<IamTenantAppInitializationRoleDataScopeGrantDefinition>>
            ROLE_DATA_SCOPE_GRANT_LIST_TYPE = new TypeReference<>() {
            };
    private static final TypeReference<Map<String, Object>> SUMMARY_TYPE = new TypeReference<>() {
    };

    private final IamTenantAppInitializationTemplateMapper templateMapper;
    private final IamTenantAppInitializationTemplateVersionMapper versionMapper;
    private final IamTenantAppInitializationExecutionMapper executionMapper;
    private final ObjectMapper objectMapper;
    private final IamInitializationPublicationMapper publications;
    private final io.saasforge.cache.adapter.metadata.NativeMetadataContentCache contentCache;

    public MybatisPlusIamTenantAppInitializationRepository(
            IamTenantAppInitializationTemplateMapper templateMapper,
            IamTenantAppInitializationTemplateVersionMapper versionMapper,
            IamTenantAppInitializationExecutionMapper executionMapper,
            ObjectMapper objectMapper,
            IamInitializationPublicationMapper publications
    ) {
        this(templateMapper, versionMapper, executionMapper, objectMapper, publications, null);
    }

    public MybatisPlusIamTenantAppInitializationRepository(IamTenantAppInitializationTemplateMapper templateMapper,
            IamTenantAppInitializationTemplateVersionMapper versionMapper, IamTenantAppInitializationExecutionMapper executionMapper,
            ObjectMapper objectMapper, IamInitializationPublicationMapper publications,
            io.saasforge.cache.adapter.metadata.NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.publications = Objects.requireNonNull(publications);
        this.templateMapper = Objects.requireNonNull(templateMapper, "templateMapper must not be null");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper must not be null");
        this.executionMapper = Objects.requireNonNull(executionMapper, "executionMapper must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override public List<IamTenantAppInitializationTemplateVersion> listExactVersions(Long appId,Long templateId) {
        requireExactIdentity(appId, templateId);
        return readVersions(appId, templateId, 0, 4097).stream().map(this::toVersion).toList();
    }
    @Override public void lockApp(Long appId) {
        if (appId == null || appId <= 0 || !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("IAM publication transaction required");
        templateMapper.lockApp(appId);
    }
    @Override public void recordPublication(Publication publication) {
        if (publications.insert(publication) != 1) throw new IllegalStateException("IAM publication fact missing");
    }
    @Override public Optional<Publication> findPublication(Long appId, Long templateId, Long versionId) {
        requireExactIdentity(appId,templateId);
        if (versionId == null || versionId <= 0) throw new IllegalArgumentException("versionId required");
        return Optional.ofNullable(publications.find(appId,templateId,versionId));
    }
    @Override
    public void saveTemplate(IamTenantAppInitializationTemplate template) {
        Objects.requireNonNull(template, "template must not be null");
        IamTenantAppInitializationTemplateEntity entity = toTemplateEntity(template);
        if (templateMapper.selectById(template.templateId()) == null) {
            templateMapper.insert(entity);
            return;
        }
        long expectedVersionNo = template.versionNo() - 1;
        if (expectedVersionNo < 0 || templateMapper.updateByAppIdAndVersion(entity, expectedVersionNo) != 1) {
            throw new OptimisticLockingFailureException("tenant app initialization template changed concurrently");
        }
    }

    @Override
    public Optional<IamTenantAppInitializationTemplate> findTemplateById(Long templateId) {
        if (templateId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(templateMapper.selectById(templateId)).map(this::toTemplate);
    }

    @Override
    public Optional<IamTenantAppInitializationTemplate> findTemplateByAppIdAndCode(Long appId, String templateCode) {
        if (appId == null || !hasText(templateCode)) {
            return Optional.empty();
        }
        return selectTemplates(Wrappers.lambdaQuery(IamTenantAppInitializationTemplateEntity.class)
                        .eq(IamTenantAppInitializationTemplateEntity::getAppId, appId)
                        .eq(IamTenantAppInitializationTemplateEntity::getTemplateCode, templateCode.trim()))
                .stream()
                .findFirst()
                .map(this::toTemplate);
    }

    @Override
    public List<IamTenantAppInitializationTemplate> findTemplatesByAppId(Long appId) {
        if (appId == null) {
            return List.of();
        }
        return selectTemplates(Wrappers.lambdaQuery(IamTenantAppInitializationTemplateEntity.class)
                        .eq(IamTenantAppInitializationTemplateEntity::getAppId, appId)
                        .orderByAsc(IamTenantAppInitializationTemplateEntity::getTemplateCode))
                .stream()
                .map(this::toTemplate)
                .toList();
    }

    @Override
    public Optional<IamTenantAppInitializationTemplate> findActiveTemplateByAppId(Long appId) {
        if (appId == null) {
            return Optional.empty();
        }
        return selectTemplates(Wrappers.lambdaQuery(IamTenantAppInitializationTemplateEntity.class)
                        .eq(IamTenantAppInitializationTemplateEntity::getAppId, appId)
                        .eq(IamTenantAppInitializationTemplateEntity::getStatus, ACTIVE_TEMPLATE_STATUS)
                        .orderByDesc(IamTenantAppInitializationTemplateEntity::getUpdatedAt)
                        .last("limit 1"))
                .stream()
                .findFirst()
                .map(this::toTemplate);
    }

    private List<IamTenantAppInitializationTemplateEntity> selectTemplates(com.baomidou.mybatisplus.core.conditions.Wrapper<IamTenantAppInitializationTemplateEntity> selector) {
        return templateMapper.selectRuntimeRows(selector);
    }

    @Override
    public void saveTemplateVersion(IamTenantAppInitializationTemplateVersion version) {
        versionMapper.insert(toVersionEntity(Objects.requireNonNull(version, "version")));
    }

    @Override
    public Optional<IamTenantAppInitializationTemplateVersion> findTemplateVersionById(Long appId, Long versionId) {
        requireApp(appId);
        if (versionId == null || versionId <= 0) throw new IllegalArgumentException("versionId required");
        return Optional.ofNullable(readVersion(appId, null, versionId)).map(this::toVersion);
    }

    @Override
    public Optional<IamTenantAppInitializationTemplateVersion> findActiveVersionByAppId(Long appId) {
        requireApp(appId);
        return findActiveTemplateByAppId(appId).map(IamTenantAppInitializationTemplate::activeVersionId)
                .flatMap(versionId -> findTemplateVersionById(appId, versionId));
    }

    @Override
    public List<IamTenantAppInitializationTemplateVersion> findTemplateVersionsByTemplateId(Long appId, Long templateId) {
        requireExactIdentity(appId, templateId);
        return readVersions(appId, templateId, 0, 4097).stream().map(this::toVersion).toList();
    }

    private IamTenantAppInitializationTemplateVersionEntity readVersion(Long appId, Long templateId, Long versionId) {
        return contentCache == null ? versionMapper.selectSourceVersion(appId, templateId, versionId) : contentCache.read(IamInitializationContent.DEFINITION,
                io.saasforge.cache.core.CacheDataScope.app(appId), () -> versionMapper.selectSourceVersion(appId, templateId, versionId),
                () -> versionMapper.selectVersionDescriptor(appId, templateId, versionId), versionMapper::selectExactContent);
    }

    private List<IamTenantAppInitializationTemplateVersionEntity> readVersions(Long appId, Long templateId, int offset, int limit) {
        return contentCache == null ? versionMapper.selectSourceVersions(appId, templateId, offset, limit) : contentCache.readAll(IamInitializationContent.DEFINITION,
                io.saasforge.cache.core.CacheDataScope.app(appId), () -> versionMapper.selectSourceVersions(appId, templateId, offset, limit),
                () -> versionMapper.selectVersionDescriptors(appId, templateId, offset, limit), versionMapper::selectExactContent);
    }

    private static void requireApp(Long appId) {
        if (appId == null || appId <= 0) throw new IllegalArgumentException("Positive App required");
    }

    @Override
    public void activateTemplateVersion(
            Long templateId,
            Long versionId,
            PrincipalType updatedByType,
            Long updatedById,
            Instant now
    ) {
        IamTenantAppInitializationTemplate template = findTemplateById(templateId)
                .orElseThrow(() -> new IllegalArgumentException("template not found: " + templateId));
        saveTemplate(template.withActiveVersion(versionId, updatedByType, updatedById, now));
    }

    @Override
    public boolean existsExecutionByTemplateVersionId(Long versionId) {
        if (versionId == null) {
            return false;
        }
        Long count = executionMapper.selectCount(Wrappers.lambdaQuery(IamTenantAppInitializationExecutionEntity.class)
                .eq(IamTenantAppInitializationExecutionEntity::getTemplateVersionId, versionId));
        return count != null && count > 0;
    }

    @Override
    public void deleteTemplateVersion(Long templateId, Long versionId) {
        if (templateId == null || versionId == null) {
            return;
        }
        versionMapper.delete(Wrappers.lambdaQuery(IamTenantAppInitializationTemplateVersionEntity.class)
                .eq(IamTenantAppInitializationTemplateVersionEntity::getTemplateId, templateId)
                .eq(IamTenantAppInitializationTemplateVersionEntity::getId, versionId));
    }

    @Override
    public void saveExecution(IamTenantAppInitializationExecution execution) {
        Objects.requireNonNull(execution, "execution must not be null");
        IamTenantAppInitializationExecutionEntity entity = toExecutionEntity(execution);
        if (executionMapper.selectById(execution.executionId()) == null) {
            executionMapper.insert(entity);
            return;
        }
        long expectedVersionNo = execution.versionNo() - 1;
        if (expectedVersionNo < 0 || executionMapper.updateByTenantIdAndVersion(entity, expectedVersionNo) != 1) {
            throw new OptimisticLockingFailureException("tenant app initialization execution changed concurrently");
        }
    }

    @Override
    public Optional<IamTenantAppInitializationExecution> findExecutionById(Long executionId) {
        if (executionId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(executionMapper.selectById(executionId)).map(this::toExecution);
    }

    @Override
    public Optional<IamTenantAppInitializationExecution> findExecutionByIdempotencyKey(
            Long tenantId,
            String idempotencyKey
    ) {
        if (tenantId == null || !hasText(idempotencyKey)) {
            return Optional.empty();
        }
        return executionMapper.selectList(Wrappers.lambdaQuery(IamTenantAppInitializationExecutionEntity.class)
                        .eq(IamTenantAppInitializationExecutionEntity::getTenantId, tenantId)
                        .eq(IamTenantAppInitializationExecutionEntity::getIdempotencyKey, idempotencyKey.trim()))
                .stream()
                .findFirst()
                .map(this::toExecution);
    }

    private IamTenantAppInitializationTemplate toTemplate(IamTenantAppInitializationTemplateEntity entity) {
        return new IamTenantAppInitializationTemplate(
                entity.getId(),
                entity.getAppId(),
                entity.getTemplateCode(),
                entity.getTemplateName(),
                IamTenantAppInitializationTemplateStatus.valueOf(entity.getStatus()),
                entity.getActiveVersionId(),
                entity.getDescription(),
                PrincipalType.valueOf(entity.getCreatedByType()),
                entity.getCreatedById(),
                PrincipalType.valueOf(entity.getUpdatedByType()),
                entity.getUpdatedById(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                Objects.requireNonNull(entity.getVersionNo(), "versionNo")
        );
    }

    private IamTenantAppInitializationTemplateEntity toTemplateEntity(
            IamTenantAppInitializationTemplate template
    ) {
        IamTenantAppInitializationTemplateEntity entity = new IamTenantAppInitializationTemplateEntity();
        entity.setId(template.templateId());
        entity.setAppId(template.appId());
        entity.setTemplateCode(template.templateCode());
        entity.setTemplateName(template.templateName());
        entity.setStatus(template.status().name());
        entity.setActiveVersionId(template.activeVersionId());
        entity.setDescription(template.description());
        entity.setCreatedByType(template.createdByType().name());
        entity.setCreatedById(template.createdById());
        entity.setUpdatedByType(template.updatedByType().name());
        entity.setUpdatedById(template.updatedById());
        entity.setCreatedAt(template.createdAt());
        entity.setUpdatedAt(template.updatedAt());
        entity.setVersionNo(template.versionNo());
        return entity;
    }

    private IamTenantAppInitializationTemplateVersion toVersion(
            IamTenantAppInitializationTemplateVersionEntity entity
    ) {
        return new IamTenantAppInitializationTemplateVersion(
                entity.getId(),
                entity.getTemplateId(),
                entity.getAppId(),
                Objects.requireNonNull(entity.getVersionNo(), "versionNo"),
                IamTenantAppInitializationVersionStatus.valueOf(entity.getStatus()),
                entity.getDescription(),
                read(entity.getRoleDefinitions(), ROLE_LIST_TYPE),
                read(entity.getDataScopeDefinitions(), DATA_SCOPE_LIST_TYPE),
                read(entity.getRolePermissionGrants(), ROLE_PERMISSION_GRANT_LIST_TYPE),
                read(entity.getRoleDataScopeGrants(), ROLE_DATA_SCOPE_GRANT_LIST_TYPE),
                PrincipalType.valueOf(entity.getCreatedByType()),
                entity.getCreatedById(),
                entity.getCreatedAt(),
                entity.getPublishedAt()
        );
    }

    private IamTenantAppInitializationTemplateVersionEntity toVersionEntity(
            IamTenantAppInitializationTemplateVersion version
    ) {
        IamTenantAppInitializationTemplateVersionEntity entity = new IamTenantAppInitializationTemplateVersionEntity();
        entity.setId(version.versionId());
        entity.setTemplateId(version.templateId());
        entity.setAppId(version.appId());
        entity.setVersionNo(version.versionNo());
        entity.setStatus(version.status().name());
        entity.setDescription(version.description());
        entity.setRoleDefinitions(write(version.roles()));
        entity.setDataScopeDefinitions(write(version.dataScopes()));
        entity.setRolePermissionGrants(write(version.rolePermissionGrants()));
        entity.setRoleDataScopeGrants(write(version.roleDataScopeGrants()));
        entity.setCreatedByType(version.createdByType().name());
        entity.setCreatedById(version.createdById());
        entity.setCreatedAt(version.createdAt());
        entity.setPublishedAt(version.publishedAt());
        return entity;
    }

    private IamTenantAppInitializationExecution toExecution(IamTenantAppInitializationExecutionEntity entity) {
        return new IamTenantAppInitializationExecution(
                entity.getId(),
                entity.getTenantId(),
                entity.getAppId(),
                entity.getTemplateId(),
                entity.getTemplateVersionId(),
                IamTenantAppInitializationExecutionStatus.valueOf(entity.getStatus()),
                entity.getTriggerMode(),
                entity.getAsyncJobId(),
                entity.getIdempotencyKey(),
                readSummary(entity.getSummary()),
                entity.getErrorSummary(),
                PrincipalType.valueOf(entity.getTriggeredByType()),
                entity.getTriggeredById(),
                entity.getStartedAt(),
                entity.getFinishedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                Objects.requireNonNull(entity.getVersionNo(), "versionNo")
        );
    }

    private IamTenantAppInitializationExecutionEntity toExecutionEntity(
            IamTenantAppInitializationExecution execution
    ) {
        IamTenantAppInitializationExecutionEntity entity = new IamTenantAppInitializationExecutionEntity();
        entity.setId(execution.executionId());
        entity.setTenantId(execution.tenantId());
        entity.setAppId(execution.appId());
        entity.setTemplateId(execution.templateId());
        entity.setTemplateVersionId(execution.templateVersionId());
        entity.setStatus(execution.status().name());
        entity.setTriggerMode(execution.triggerMode());
        entity.setAsyncJobId(execution.asyncJobId());
        entity.setIdempotencyKey(execution.idempotencyKey());
        entity.setSummary(write(execution.summary()));
        entity.setErrorSummary(execution.errorSummary());
        entity.setTriggeredByType(execution.triggeredByType().name());
        entity.setTriggeredById(execution.triggeredById());
        entity.setStartedAt(execution.startedAt());
        entity.setFinishedAt(execution.finishedAt());
        entity.setCreatedAt(execution.createdAt());
        entity.setUpdatedAt(execution.updatedAt());
        entity.setVersionNo(execution.versionNo());
        return entity;
    }

    private Map<String, Object> readSummary(String json) {
        if (!hasText(json)) {
            return Map.of();
        }
        return read(json, SUMMARY_TYPE);
    }

    private <T> T read(String json, TypeReference<T> type) {
        String payload = hasText(json) ? json : "[]";
        try {
            return objectMapper.readValue(payload, type);
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to parse tenant app initialization payload", exception);
        }
    }

    private String write(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload == null ? List.of() : payload);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("failed to serialize tenant app initialization payload", exception);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
