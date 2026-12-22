package io.saasforge.workflow.adapter.memory;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogItem;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.saasforge.workflow.port.WorkflowTemplateRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class InMemoryWorkflowTemplateRepository implements WorkflowTemplateRepository {
    @Override public synchronized List<HistoryRevision> pageExactHistory(Long appId, Long ownerTenantId, String code, int offset, int limit) {
        return exactHistory(appId, ownerTenantId, code).stream().skip(offset).limit(limit)
                .map(row -> new HistoryRevision(row, storageVersions.get(row.id()), null, null)).toList();
    }
    @Override public synchronized long countExactHistory(Long appId, Long ownerTenantId, String code) {
        return exactHistory(appId, ownerTenantId, code).size();
    }
    @Override public synchronized Optional<HistoryRevision> findExactHistory(Long appId, Long ownerTenantId, String code, Long id) {
        return exactHistory(appId, ownerTenantId, code).stream().filter(row -> row.id().equals(id)).findFirst()
                .map(row -> new HistoryRevision(row, storageVersions.get(row.id()), null, null));
    }
    @Override public synchronized Optional<WorkflowTemplate> findExactLatest(Long appId, Long ownerTenantId, String code, boolean publishedOnly) {
        return exactHistory(appId, ownerTenantId, code).stream().filter(row -> !publishedOnly || row.status() == WorkflowTemplateStatus.PUBLISHED).findFirst();
    }
    private List<WorkflowTemplate> exactHistory(Long appId, Long tenant, String code) {
        return templates.stream().filter(row -> row.appId().equals(appId) && Objects.equals(row.tenantId(), tenant) && row.flowCode().equals(code))
                .sorted(Comparator.comparingInt(WorkflowTemplate::version).thenComparing(WorkflowTemplate::id).reversed()).toList();
    }


    private final List<WorkflowTemplate> templates = new ArrayList<>();
    private final Map<Long, Long> storageVersions = new LinkedHashMap<>();

    @Override
    public synchronized Optional<WorkflowTemplate> findByIdForRuntime(Long appId, Long tenantId, Long templateId) {
        requireRuntimeScope(appId, tenantId);
        if (templateId == null || templateId <= 0) {
            throw new IllegalArgumentException("templateId must be positive");
        }
        return findById(templateId).filter(template -> template.appId().equals(appId)
                && (template.tenantId() == null || template.tenantId().equals(tenantId)));
    }

    @Override
    public synchronized Optional<WorkflowTemplate> findCurrentPublishedForStart(Long appId, Long tenantId, String flowCode) {
        requireRuntimeScope(appId, tenantId);
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must be nonblank");
        }
        // Selection only: this test adapter does not simulate database row locks or transaction snapshots.
        return findCurrentPublished(appId, tenantId, flowCode);
    }

    private static void requireRuntimeScope(Long appId, Long tenantId) {
        if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("Runtime template reads require a positive appId and tenantId");
        }
    }

    @Override
    public synchronized void save(WorkflowTemplate template) {
        WorkflowTemplate current = findExact(template.appId(), template.tenantId(), template.flowCode(), template.version())
                .orElseThrow(InMemoryWorkflowTemplateRepository::identityConflict);
        if (!Objects.equals(template.id(), current.id()) || !sameSemanticKey(template, current)) throw identityConflict();
        if (current.status() != WorkflowTemplateStatus.DRAFT || template.status() != WorkflowTemplateStatus.DRAFT
                || template.audit().versionNo() != current.audit().versionNo() + 1
                || !template.audit().createdBy().equals(current.audit().createdBy())
                || !template.audit().createdAt().equals(current.audit().createdAt())) {
            throw io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority.versionConflict();
        }
        templates.remove(current);
        templates.add(template);
        storageVersions.put(template.id(), template.audit().versionNo());
    }

    @Override
    public synchronized void insert(WorkflowTemplate template) {
        boolean semanticKeyExists = findExact(
                template.appId(),
                template.tenantId(),
                template.flowCode(),
                template.version()
        ).isPresent();
        if (template.id() != null && (findById(template.id()).isPresent() || semanticKeyExists)) {
            throw identityConflict();
        }
        if (semanticKeyExists) {
            throw new ApplicationException(
                    ErrorType.CONFLICT,
                    "WORKFLOW_TEMPLATE_VERSION_CONFLICT",
                    "Workflow template version was allocated concurrently; retry the request"
            );
        }
        WorkflowTemplate persisted = withStableId(template, null);
        templates.add(persisted);
        storageVersions.put(persisted.id(), 0L);
    }

    @Override
    public synchronized Optional<WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, String flowCode) {
        return templates.stream()
                .filter(template -> template.appId().equals(appId))
                .filter(template -> template.flowCode().equals(flowCode))
                .filter(template -> template.tenantId() == null || template.tenantId().equals(tenantId))
                .filter(template -> template.status() == WorkflowTemplateStatus.PUBLISHED)
                .max(Comparator
                        .comparing((WorkflowTemplate template) -> template.tenantId() != null && template.tenantId().equals(tenantId))
                        .thenComparingInt(WorkflowTemplate::version));
    }

    @Override
    public synchronized Optional<WorkflowTemplate> findByVersion(Long appId, Long tenantId, String flowCode, int version) {
        return templates.stream()
                .filter(template -> template.appId().equals(appId))
                .filter(template -> template.tenantId() == null || Objects.equals(template.tenantId(), tenantId))
                .filter(template -> template.flowCode().equals(flowCode))
                .filter(template -> template.version() == version)
                .max(Comparator.comparing(template -> template.tenantId() != null));
    }

    @Override
    public synchronized Optional<WorkflowTemplate> findByVersionForUpdate(
            Long appId,
            Long tenantId,
            String flowCode,
            int version
    ) {
        return findExact(appId, tenantId, flowCode, version);
    }

    @Override
    public synchronized Optional<WorkflowTemplate> findLatestTenantVersion(Long appId, Long tenantId, String flowCode) {
        return templates.stream()
                .filter(template -> template.appId().equals(appId))
                .filter(template -> Objects.equals(template.tenantId(), tenantId))
                .filter(template -> template.flowCode().equals(flowCode))
                .max(Comparator.comparingInt(WorkflowTemplate::version));
    }

    @Override
    public synchronized Optional<WorkflowTemplate> findExactByVersion(
            Long appId, Long ownerTenantId, String flowCode, int version
    ) {
        if (appId == null || appId <= 0 || (ownerTenantId != null && ownerTenantId <= 0)
                || flowCode == null || flowCode.isBlank() || version <= 0) {
            throw new IllegalArgumentException("Invalid exact workflow template key");
        }
        return findExact(appId, ownerTenantId, flowCode, version);
    }

    @Override
    public synchronized Optional<LockedWorkflowTemplateRevision> findExactByVersionForUpdate(
            Long appId, Long ownerTenantId, String flowCode, int version
    ) {
        return findExactByVersion(appId, ownerTenantId, flowCode, version)
                .map(template -> new LockedWorkflowTemplateRevision(template, storageVersions.get(template.id())));
    }

    @Override
    public synchronized boolean publishExact(LockedWorkflowTemplateRevision expected, WorkflowTemplatePublicationFields publication) {
        Objects.requireNonNull(publication, "publication must not be null");
        if (!matchesRevision(expected, WorkflowTemplateStatus.DRAFT)) {
            return false;
        }
        replaceRelease(expected.template(), WorkflowTemplateStatus.PUBLISHED, publication.compiledPayload(),
                publication.contentHash(), publication.publishedAt(), publication.actor(), publication.publishedAt());
        return true;
    }

    @Override
    public synchronized boolean publishSealedExact(LockedWorkflowTemplateRevision expected, WorkflowTemplatePublicationFields publication) {
        if (!matchesRevision(expected, WorkflowTemplateStatus.SEALED)) return false;
        replaceRelease(expected.template(), WorkflowTemplateStatus.PUBLISHED, publication.compiledPayload(),
                publication.contentHash(), publication.publishedAt(), publication.actor(), publication.publishedAt());
        return true;
    }

    @Override public synchronized boolean compileSealedExact(LockedWorkflowTemplateRevision expected,
            io.saasforge.workflow.core.template.WorkflowTemplateCompilationFields compilation) {
        if (!matchesRevision(expected, WorkflowTemplateStatus.SEALED) || !expected.template().compiledPayload().isEmpty()
                || expected.template().contentHash() != null) return false;
        replaceRelease(expected.template(), WorkflowTemplateStatus.SEALED, compilation.compiledPayload(), compilation.contentHash(), null, compilation.actor(), compilation.compiledAt());
        return true;
    }

    @Override
    public synchronized boolean archiveExact(LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplateModification modification) {
        Objects.requireNonNull(modification, "modification");
        if (!matchesRevision(expected, WorkflowTemplateStatus.PUBLISHED)) {
            return false;
        }
        WorkflowTemplate template = findById(expected.template().id()).orElseThrow();
        replaceRelease(template, WorkflowTemplateStatus.ARCHIVED, template.compiledPayload(), template.contentHash(),
                template.publishedAt(), modification.actor(), modification.updatedAt());
        return true;
    }

    private boolean matchesRevision(LockedWorkflowTemplateRevision expected, WorkflowTemplateStatus status) {
        Objects.requireNonNull(expected, "expected must not be null");
        if (expected.template().status() != status) {
            throw new IllegalArgumentException("Expected workflow template status must be " + status);
        }
        Math.incrementExact(expected.versionNo());
        WorkflowTemplate target = expected.template();
        return findExact(target.appId(), target.tenantId(), target.flowCode(), target.version())
                .filter(current -> current.id().equals(target.id()) && current.status() == status
                        && storageVersions.get(current.id()) == expected.versionNo()).isPresent();
    }

    private void replaceRelease(WorkflowTemplate template, WorkflowTemplateStatus status,
                                Map<String, Object> payload, String hash, Instant publishedAt, MetadataMaintenanceActor actor, Instant updatedAt) {
        WorkflowTemplate current = findById(template.id()).orElseThrow();
        WorkflowTemplate updated = new WorkflowTemplate(current.id(), current.appId(), current.tenantId(),
                current.flowCode(), current.flowName(), current.flowMode(), current.version(), status,
                current.serviceScope(), current.nodes(), current.templateConfig(), current.graphDefinition(),
                payload, hash, current.description(), publishedAt, current.audit().changed(actor, updatedAt));
        templates.remove(current);
        templates.add(updated);
        storageVersions.put(current.id(), updated.audit().versionNo());
    }

    @Override
    public synchronized WorkflowTemplateCatalogPage page(
            Long appId,
            Long tenantId,
            WorkflowTemplateCatalogQuery query
    ) {
        Objects.requireNonNull(query, "query must not be null");
        List<WorkflowTemplateCatalogItem> items = scopedTemplates(appId, tenantId).stream()
                .collect(
                        LinkedHashMap<String, List<WorkflowTemplate>>::new,
                        (groups, template) -> groups.computeIfAbsent(template.flowCode(), key -> new ArrayList<>()).add(template),
                        Map::putAll
                )
                .values()
                .stream()
                .map(this::catalogItem)
                .filter(item -> matchesKeyword(item, query.keyword()))
                .filter(item -> query.flowMode() == null || item.flowMode() == query.flowMode())
                .filter(item -> query.status() == null || item.latestStatus() == query.status())
                .sorted(Comparator.comparing(WorkflowTemplateCatalogItem::flowCode))
                .toList();
        int from = Math.min(query.offset(), items.size());
        int to = Math.min(from + query.pageSize(), items.size());
        return new WorkflowTemplateCatalogPage(items.subList(from, to), items.size(), query.pageNo(), query.pageSize());
    }

    @Override
    public synchronized List<WorkflowTemplateVersionItem> listVersions(Long appId, Long tenantId, String flowCode) {
        String requiredFlowCode = Objects.requireNonNull(flowCode, "flowCode must not be null");
        return scopedTemplates(appId, tenantId).stream()
                .filter(template -> template.flowCode().equals(requiredFlowCode))
                .sorted(Comparator.comparingInt(WorkflowTemplate::version).reversed())
                .map(template -> new WorkflowTemplateVersionItem(
                        template.tenantId() == null ? io.saasforge.metadata.MetadataScope.APP : io.saasforge.metadata.MetadataScope.TENANT,
                        template.flowCode(),
                        template.version(),
                        template.flowMode(),
                        template.status(),
                        template.publishedAt(),
                        template.publishedAt()
                ))
                .toList();
    }

    private List<WorkflowTemplate> scopedTemplates(Long appId, Long tenantId) {
        return templates.stream()
                .filter(template -> template.appId().equals(appId))
                .filter(template -> Objects.equals(template.tenantId(), tenantId))
                .toList();
    }

    private Optional<WorkflowTemplate> findExact(Long appId, Long tenantId, String flowCode, int version) {
        return templates.stream()
                .filter(template -> template.appId().equals(appId))
                .filter(template -> Objects.equals(template.tenantId(), tenantId))
                .filter(template -> template.flowCode().equals(flowCode))
                .filter(template -> template.version() == version)
                .findFirst();
    }

    private Optional<WorkflowTemplate> findById(Long id) {
        return templates.stream()
                .filter(template -> Objects.equals(template.id(), id))
                .findFirst();
    }

    private static boolean sameSemanticKey(WorkflowTemplate left, WorkflowTemplate right) {
        return Objects.equals(left.appId(), right.appId())
                && Objects.equals(left.tenantId(), right.tenantId())
                && Objects.equals(left.flowCode(), right.flowCode())
                && left.version() == right.version();
    }

    private static ApplicationException identityConflict() {
        return new ApplicationException(
                ErrorType.CONFLICT,
                "WORKFLOW_TEMPLATE_IDENTITY_CONFLICT",
                "Workflow template ID and semantic scope identify different storage rows"
        );
    }

    private WorkflowTemplate withStableId(WorkflowTemplate template, Long existingId) {
        Long id = template.id() == null
                ? Objects.requireNonNullElseGet(existingId, MybatisPlusIdGenerator::nextId)
                : template.id();
        return new WorkflowTemplate(
                id,
                template.appId(),
                template.tenantId(),
                template.flowCode(),
                template.flowName(),
                template.flowMode(),
                template.version(),
                template.status(),
                template.serviceScope(),
                template.nodes(),
                template.templateConfig(),
                template.graphDefinition(),
                template.compiledPayload(),
                template.contentHash(),
                template.description(),
                template.publishedAt()
        , template.audit());
    }

    private WorkflowTemplateCatalogItem catalogItem(List<WorkflowTemplate> versions) {
        WorkflowTemplate latest = versions.stream()
                .max(Comparator.comparingInt(WorkflowTemplate::version))
                .orElseThrow();
        Optional<WorkflowTemplate> published = versions.stream()
                .filter(template -> template.status() == WorkflowTemplateStatus.PUBLISHED)
                .max(Comparator.comparingInt(WorkflowTemplate::version));
        return new WorkflowTemplateCatalogItem(
                latest.tenantId() == null ? io.saasforge.metadata.MetadataScope.APP : io.saasforge.metadata.MetadataScope.TENANT,
                latest.flowCode(),
                latest.flowName(),
                latest.flowMode(),
                latest.version(),
                latest.status(),
                published.map(WorkflowTemplate::version).orElse(null),
                published.map(WorkflowTemplate::publishedAt).orElse(null),
                latest.publishedAt()
        );
    }

    private boolean matchesKeyword(WorkflowTemplateCatalogItem item, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String lowered = keyword.toLowerCase(Locale.ROOT);
        return item.flowCode().toLowerCase(Locale.ROOT).contains(lowered)
                || item.flowName().toLowerCase(Locale.ROOT).contains(lowered);
    }
}
