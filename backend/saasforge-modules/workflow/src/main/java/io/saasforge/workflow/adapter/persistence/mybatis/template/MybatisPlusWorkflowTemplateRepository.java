package io.saasforge.workflow.adapter.persistence.mybatis.template;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority;
import io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogItem;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.saasforge.workflow.core.template.StoredTemplateDataException;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class MybatisPlusWorkflowTemplateRepository implements WorkflowTemplateRepository {
    private static Long publishedActor(String value) {
        if (value == null) return null;
        if (!value.matches("[1-9][0-9]{0,18}")) throw StoredTemplateDataException.invalid();
        try { return Long.valueOf(value); }
        catch (NumberFormatException invalidActor) { throw StoredTemplateDataException.invalid(); }
    }
    @Override public List<HistoryRevision> pageExactHistory(Long appId, Long ownerTenantId, String code, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return mapper.selectList(historyQuery(appId, ownerTenantId, code).orderByDesc("version", "id")
                .last("limit " + limit + " offset " + offset)).stream()
                .map(row -> new HistoryRevision(converter.toDomain(row), row.getVersionNo(), row.getUpdatedAt(), publishedActor(row.getPublishedBy()))).toList();
    }
    @Override public long countExactHistory(Long appId, Long ownerTenantId, String code) {
        return mapper.selectCount(historyQuery(appId, ownerTenantId, code));
    }
    @Override public Optional<HistoryRevision> findExactHistory(Long appId, Long ownerTenantId, String code, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("Positive template id required");
        return Optional.ofNullable(mapper.selectOne(historyQuery(appId, ownerTenantId, code).eq("id", id)))
                .map(row -> new HistoryRevision(converter.toDomain(row), row.getVersionNo(), row.getUpdatedAt(), publishedActor(row.getPublishedBy())));
    }
    @Override public Optional<WorkflowTemplate> findExactLatest(Long appId, Long ownerTenantId, String code, boolean publishedOnly) {
        return Optional.ofNullable(mapper.selectOne(historyQuery(appId, ownerTenantId, code)
                .eq(publishedOnly, "status", "PUBLISHED").orderByDesc("version", "id").last("limit 1"))).map(converter::toDomain);
    }
    private static com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<WorkflowTemplateEntity> historyQuery(Long appId, Long ownerTenantId, String code) {
        if (appId == null || appId <= 0 || ownerTenantId != null && ownerTenantId <= 0 || code == null || code.isBlank()) {
            throw new IllegalArgumentException("Exact template owner and code required");
        }
        var query = Wrappers.<WorkflowTemplateEntity>query().eq("app_id", appId).eq("flow_code", code);
        if (ownerTenantId == null) query.isNull("tenant_id"); else query.eq("tenant_id", ownerTenantId);
        return query;
    }


    private final WorkflowTemplateMapper mapper;
    private final WorkflowTemplateEntityConverter converter;
    private final WorkflowTemplateLifecycleTransactionGuard lifecycleGuard;
    private final NativeMetadataContentCache contentCache;

    public MybatisPlusWorkflowTemplateRepository(WorkflowTemplateMapper mapper, ObjectMapper objectMapper, java.time.Clock clock) {
        this(mapper, new WorkflowTemplateEntityConverter(objectMapper, clock));
    }

    public MybatisPlusWorkflowTemplateRepository(
            WorkflowTemplateMapper mapper,
            WorkflowTemplateEntityConverter converter
    ) {
        this(mapper, converter, new SpringWorkflowTemplateLifecycleTransactionGuard());
    }

    public MybatisPlusWorkflowTemplateRepository(
            WorkflowTemplateMapper mapper, ObjectMapper objectMapper, java.time.Clock clock, WorkflowTemplateLifecycleTransactionGuard lifecycleGuard
    ) {
        this(mapper, new WorkflowTemplateEntityConverter(objectMapper, clock), lifecycleGuard);
    }

    public MybatisPlusWorkflowTemplateRepository(
            WorkflowTemplateMapper mapper, WorkflowTemplateEntityConverter converter,
            WorkflowTemplateLifecycleTransactionGuard lifecycleGuard
    ) {
        this(mapper, converter, lifecycleGuard, null);
    }

    public MybatisPlusWorkflowTemplateRepository(WorkflowTemplateMapper mapper, WorkflowTemplateEntityConverter converter,
            WorkflowTemplateLifecycleTransactionGuard lifecycleGuard, NativeMetadataContentCache contentCache) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.lifecycleGuard = Objects.requireNonNull(lifecycleGuard, "lifecycleGuard must not be null");
        this.contentCache = contentCache;
    }

    @Override
    public Optional<WorkflowTemplate> findByIdForRuntime(Long appId, Long tenantId, Long templateId) {
        requireRuntimeScope(appId, tenantId);
        if (templateId == null || templateId <= 0) {
            throw new IllegalArgumentException("templateId must be positive");
        }
        var row = contentCache == null ? mapper.selectByIdForRuntime(appId, tenantId, templateId)
                : contentCache.read(WorkflowTemplateContent.DEFINITION, CacheDataScope.app(appId),
                        () -> mapper.selectByIdForRuntime(appId, tenantId, templateId),
                        () -> mapper.selectRuntimeDescriptor(appId, tenantId, templateId), mapper::selectExactContent);
        return Optional.ofNullable(row).map(converter::toDomain);
    }

    @Override
    public Optional<WorkflowTemplate> findCurrentPublishedForStart(Long appId, Long tenantId, String flowCode) {
        requireRuntimeScope(appId, tenantId);
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must be nonblank");
        }
        lifecycleGuard.requireReadCommittedTransaction();
        return Optional.ofNullable(mapper.selectCurrentPublishedForStart(appId, tenantId, flowCode)).map(converter::toDomain);
    }

    private static void requireRuntimeScope(Long appId, Long tenantId) {
        if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("Runtime template reads require a positive appId and tenantId");
        }
    }

    @Override
    public void save(WorkflowTemplate template) {
        Objects.requireNonNull(template, "template");
        if (template.id() == null || template.id() <= 0 || template.status() != WorkflowTemplateStatus.DRAFT
                || template.audit().versionNo() <= 0) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        WorkflowTemplateEntity entity = converter.toEntity(template);
        if (!changedExactlyOne(mapper.updateExactIdentity(entity, template.audit().versionNo() - 1))) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
    }

    @Override
    public void insert(WorkflowTemplate template) {
        if (template.audit().versionNo() != 0 || !template.audit().createdBy().equals(template.audit().updatedBy())
                || !template.audit().createdAt().equals(template.audit().updatedAt())) {
            throw new IllegalArgumentException("Workflow insertion requires initial creation facts");
        }
        WorkflowTemplateEntity entity = converter.toEntity(template);
        boolean suppliedIdentity = entity.getId() != null;
        if (!suppliedIdentity) {
            entity.setId(MybatisPlusIdGenerator.nextId());
        }
        try {
            mapper.insert(entity);
        } catch (DuplicateKeyException exception) {
            if (suppliedIdentity) {
                throw identityConflict(exception);
            }
            throw versionConflict(exception);
        }
    }

    @Override
    public Optional<WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, String flowCode) {
        String requiredFlowCode = Objects.requireNonNull(flowCode, "flowCode must not be null");
        return Optional.ofNullable(findCurrentPublished(appId, tenantId, Set.of(requiredFlowCode)).get(requiredFlowCode));
    }

    @Override
    public Map<String, WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, Set<String> flowCodes) {
        Long requiredAppId = requireAppId(appId);
        Long requiredTenantId = requireTenantId(tenantId);
        Set<String> requiredFlowCodes = Set.copyOf(Objects.requireNonNull(flowCodes, "flowCodes must not be null"));
        if (requiredFlowCodes.isEmpty()) {
            return Map.of();
        }
        java.util.function.Supplier<List<WorkflowTemplateEntity>> source = () -> selectPublishedCandidates(selectPublishedRows(
                Wrappers.lambdaQuery(WorkflowTemplateEntity.class)
                        .eq(WorkflowTemplateEntity::getAppId, requiredAppId)
                        .in(WorkflowTemplateEntity::getFlowCode, requiredFlowCodes)
                        .eq(WorkflowTemplateEntity::getStatus, WorkflowTemplateStatus.PUBLISHED.name())
                        .and(wrapper -> wrapper
                                .isNull(WorkflowTemplateEntity::getTenantId)
                                .or()
                                .eq(WorkflowTemplateEntity::getTenantId, requiredTenantId))
        ), requiredTenantId);
        // QueryWrapper gives a precise descriptor projection while retaining the original live selection.
        java.util.function.Supplier<List<WorkflowTemplateEntity>> headers = () -> selectPublishedCandidates(mapper.selectRuntimeRows(
                Wrappers.<WorkflowTemplateEntity>query().select(WorkflowTemplateContent.DESCRIPTOR_COLUMNS.split(","))
                        .eq("app_id", requiredAppId).in("flow_code", requiredFlowCodes).eq("status", "PUBLISHED")
                        .and(q -> q.isNull("tenant_id").or().eq("tenant_id", requiredTenantId))), requiredTenantId);
        List<WorkflowTemplateEntity> candidates = contentCache == null ? source.get()
                : contentCache.readAll(WorkflowTemplateContent.DEFINITION, CacheDataScope.app(requiredAppId),
                        () -> source.get(), headers, mapper::selectExactContent);
        Comparator<WorkflowTemplate> precedence = Comparator
                .comparing((WorkflowTemplate template) -> template.tenantId() != null
                        && template.tenantId().equals(requiredTenantId))
                .thenComparingInt(WorkflowTemplate::version);
        Map<String, WorkflowTemplate> selected = new LinkedHashMap<>();
        candidates.stream().map(converter::toDomain).forEach(candidate -> {
            WorkflowTemplate current = selected.get(candidate.flowCode());
            if (current == null || precedence.compare(candidate, current) > 0) {
                selected.put(candidate.flowCode(), candidate);
            }
        });
        return Map.copyOf(selected);
    }

    private List<WorkflowTemplateEntity> selectPublishedRows(com.baomidou.mybatisplus.core.conditions.Wrapper<WorkflowTemplateEntity> query) {
        return mapper.selectRuntimeRows(query);
    }

    private static List<WorkflowTemplateEntity> selectPublishedCandidates(List<WorkflowTemplateEntity> candidates, Long tenantId) {
        var precedence = Comparator.comparing((WorkflowTemplateEntity row) -> Objects.equals(row.getTenantId(), tenantId))
                .thenComparingInt(WorkflowTemplateEntity::getVersion);
        Map<String, WorkflowTemplateEntity> selected = new LinkedHashMap<>();
        for (var candidate : candidates) {
            var current = selected.get(candidate.getFlowCode());
            if (current == null || precedence.compare(candidate, current) > 0) selected.put(candidate.getFlowCode(), candidate);
        }
        return List.copyOf(selected.values());
    }

    @Override
    public Optional<WorkflowTemplate> findByVersion(Long appId, Long tenantId, String flowCode, int version) {
        Long requiredAppId = requireAppId(appId);
        Long requiredTenantId = requireTenantId(tenantId);
        String requiredFlowCode = Objects.requireNonNull(flowCode, "flowCode must not be null");
        java.util.function.Supplier<WorkflowTemplateEntity> source = () -> mapper.selectVisibleByAppTenantFlowCodeAndVersion(
                requiredAppId, requiredTenantId, requiredFlowCode, version);
        WorkflowTemplateEntity entity = contentCache == null ? source.get()
                : contentCache.read(WorkflowTemplateContent.DEFINITION, CacheDataScope.app(requiredAppId), source,
                        () -> mapper.selectVisibleDescriptor(requiredAppId, requiredTenantId, requiredFlowCode, version), mapper::selectExactContent);
        return Optional.ofNullable(entity).map(converter::toDomain);
    }

    @Override
    public Optional<WorkflowTemplate> findByVersionForUpdate(Long appId, Long tenantId, String flowCode, int version) {
        WorkflowTemplateEntity entity = mapper.selectByAppTenantFlowCodeAndVersionForUpdate(
                requireAppId(appId),
                requireTenantId(tenantId),
                Objects.requireNonNull(flowCode, "flowCode must not be null"),
                version
        );
        return Optional.ofNullable(entity).map(converter::toDomain);
    }

    @Override
    public Optional<WorkflowTemplate> findLatestTenantVersion(Long appId, Long tenantId, String flowCode) {
        List<WorkflowTemplateEntity> templates = mapper.selectList(
                Wrappers.lambdaQuery(WorkflowTemplateEntity.class)
                        .eq(WorkflowTemplateEntity::getAppId, requireAppId(appId))
                        .eq(WorkflowTemplateEntity::getTenantId, requireTenantId(tenantId))
                        .eq(WorkflowTemplateEntity::getFlowCode, Objects.requireNonNull(
                                flowCode,
                                "flowCode must not be null"
                        ))
                        .orderByDesc(WorkflowTemplateEntity::getVersion)
                        .last("limit 1")
        );
        return templates.stream().findFirst().map(converter::toDomain);
    }

    @Override
    public Optional<WorkflowTemplate> findExactByVersion(Long appId, Long ownerTenantId, String flowCode, int version) {
        requireExactKey(appId, ownerTenantId, flowCode, version);
        var row = contentCache == null ? mapper.selectExactByVersion(appId, ownerTenantId, flowCode, version)
                : contentCache.read(WorkflowTemplateContent.DEFINITION, CacheDataScope.app(appId),
                        () -> mapper.selectExactByVersion(appId, ownerTenantId, flowCode, version),
                        () -> mapper.selectDescriptor(historyQuery(appId, ownerTenantId, flowCode).eq("version", version)
                                .select(WorkflowTemplateContent.DESCRIPTOR_COLUMNS.split(","))), mapper::selectExactContent);
        return Optional.ofNullable(row)
                .map(converter::toDomain);
    }

    @Override
    public Optional<LockedWorkflowTemplateRevision> findExactByVersionForUpdate(
            Long appId, Long ownerTenantId, String flowCode, int version
    ) {
        requireExactKey(appId, ownerTenantId, flowCode, version);
        return Optional.ofNullable(mapper.selectExactByVersionForUpdate(appId, ownerTenantId, flowCode, version))
                .map(entity -> new LockedWorkflowTemplateRevision(converter.toDomain(entity), entity.getVersionNo()));
    }

    private static void requireExactKey(Long appId, Long ownerTenantId, String flowCode, int version) {
        if (appId == null || appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        if (ownerTenantId != null && ownerTenantId <= 0) {
            throw new IllegalArgumentException("ownerTenantId must be positive when present");
        }
        if (flowCode == null || flowCode.isBlank() || version <= 0) {
            throw new IllegalArgumentException("flowCode must be nonblank and version must be positive");
        }
    }

    @Override
    public boolean publishExact(LockedWorkflowTemplateRevision expected, WorkflowTemplatePublicationFields publication) {
        requireUpdatableRevision(expected, WorkflowTemplateStatus.DRAFT);
        Objects.requireNonNull(publication, "publication must not be null");
        return changedExactlyOne(mapper.publishExact(expected,
                converter.writeCompiledPayload(publication.compiledPayload()), publication));
    }

    @Override
    public boolean publishSealedExact(LockedWorkflowTemplateRevision expected, WorkflowTemplatePublicationFields publication) {
        requireUpdatableRevision(expected, WorkflowTemplateStatus.SEALED);
        Objects.requireNonNull(publication, "publication");
        return changedExactlyOne(mapper.publishExact(expected, converter.writeCompiledPayload(publication.compiledPayload()), publication));
    }

    @Override public boolean compileSealedExact(LockedWorkflowTemplateRevision expected,
            io.saasforge.workflow.core.template.WorkflowTemplateCompilationFields compilation) {
        requireUpdatableRevision(expected, WorkflowTemplateStatus.SEALED);
        return changedExactlyOne(mapper.compileSealedExact(expected, converter.writeCompiledPayload(compilation.compiledPayload()), compilation));
    }

    @Override
    public boolean archiveExact(LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplateModification modification) {
        requireUpdatableRevision(expected, WorkflowTemplateStatus.PUBLISHED);
        Objects.requireNonNull(modification, "modification");
        return changedExactlyOne(mapper.archiveExact(expected, modification));
    }

    private static void requireUpdatableRevision(LockedWorkflowTemplateRevision expected, WorkflowTemplateStatus status) {
        Objects.requireNonNull(expected, "expected must not be null");
        if (expected.template().status() != status) {
            throw new IllegalArgumentException("Expected workflow template status must be " + status);
        }
        Math.incrementExact(expected.versionNo());
    }

    private static boolean changedExactlyOne(int count) {
        if (count < 0 || count > 1) {
            throw new IllegalStateException("Exact workflow template update affected an unexpected row count: " + count);
        }
        return count == 1;
    }

    @Override
    public WorkflowTemplateCatalogPage page(Long appId, Long tenantId, WorkflowTemplateCatalogQuery query) {
        Long requiredAppId = requireAppId(appId);
        Long requiredTenantId = tenantId;
        WorkflowTemplateCatalogQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        String keyword = normalizeKeyword(requiredQuery.keyword());
        String flowMode = requiredQuery.flowMode() == null ? null : requiredQuery.flowMode().name();
        String status = requiredQuery.status() == null ? null : requiredQuery.status().name();
        List<WorkflowTemplateCatalogItem> items = mapper.selectTemplateCatalog(
                requiredAppId,
                requiredTenantId,
                keyword,
                flowMode,
                status,
                requiredQuery.offset(),
                requiredQuery.pageSize()
        );
        long total = mapper.countTemplateCatalog(requiredAppId, requiredTenantId, keyword, flowMode, status);
        return new WorkflowTemplateCatalogPage(items, total, requiredQuery.pageNo(), requiredQuery.pageSize());
    }

    @Override
    public List<WorkflowTemplateVersionItem> listVersions(Long appId, Long tenantId, String flowCode) {
        return mapper.selectTemplateVersions(
                requireAppId(appId),
                tenantId,
                Objects.requireNonNull(flowCode, "flowCode must not be null")
        );
    }

    private static Long requireAppId(Long appId) {
        return Objects.requireNonNull(appId, "appId must not be null");
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.trim();
    }

    private static ApplicationException versionConflict(DuplicateKeyException exception) {
        return new ApplicationException(
                ErrorType.CONFLICT,
                "WORKFLOW_TEMPLATE_VERSION_CONFLICT",
                "Workflow template version was allocated concurrently; retry the request",
                exception
        );
    }

    private static ApplicationException identityConflict(DuplicateKeyException exception) {
        return new ApplicationException(
                ErrorType.CONFLICT,
                "WORKFLOW_TEMPLATE_IDENTITY_CONFLICT",
                "Workflow template ID and semantic scope identify different storage rows",
                exception
        );
    }
}
