package io.saasforge.workflow.port;

import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public interface WorkflowTemplateRepository {
    record HistoryRevision(WorkflowTemplate template, long rowVersionNo, Instant updatedAt, Long publishedBy) { }
    List<HistoryRevision> pageExactHistory(Long appId, Long ownerTenantId, String flowCode, int offset, int limit);
    long countExactHistory(Long appId, Long ownerTenantId, String flowCode);
    Optional<HistoryRevision> findExactHistory(Long appId, Long ownerTenantId, String flowCode, Long id);
    Optional<WorkflowTemplate> findExactLatest(Long appId, Long ownerTenantId, String flowCode, boolean publishedOnly);


    void save(WorkflowTemplate template);

    void insert(WorkflowTemplate template);

    Optional<WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, String flowCode);

    /** Actual persisted identity, restricted to this App and a shared or matching runtime-tenant owner. */
    Optional<WorkflowTemplate> findByIdForRuntime(Long appId, Long tenantId, Long templateId);

    /** Caller holds an explicit READ_COMMITTED write transaction through instance insertion and commit. */
    Optional<WorkflowTemplate> findCurrentPublishedForStart(Long appId, Long tenantId, String flowCode);

    default Map<String, WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, Set<String> flowCodes) {
        Objects.requireNonNull(flowCodes, "flowCodes must not be null");
        Map<String, WorkflowTemplate> templates = new LinkedHashMap<>();
        flowCodes.forEach(flowCode -> findCurrentPublished(appId, tenantId, flowCode)
                .ifPresent(template -> templates.put(flowCode, template)));
        return Map.copyOf(templates);
    }

    Optional<WorkflowTemplate> findByVersion(Long appId, Long tenantId, String flowCode, int version);

    Optional<WorkflowTemplate> findByVersionForUpdate(Long appId, Long tenantId, String flowCode, int version);

    /** Exact ownership only: null owner means APP-shared, never visible-precedence fallback. */
    Optional<WorkflowTemplate> findExactByVersion(Long appId, Long ownerTenantId, String flowCode, int version);

    /** Caller owns the transaction and must keep this row lock through its conditional update. */
    Optional<LockedWorkflowTemplateRevision> findExactByVersionForUpdate(
            Long appId, Long ownerTenantId, String flowCode, int version
    );

    /** DRAFT -> PUBLISHED CAS. False means conflict; never inserts a missing row. */
    boolean publishExact(LockedWorkflowTemplateRevision expected, WorkflowTemplatePublicationFields publication);

    /** Installation-owned SEALED -> PUBLISHED; never consumes a normal author draft. */
    boolean publishSealedExact(LockedWorkflowTemplateRevision expected, WorkflowTemplatePublicationFields publication);

    boolean compileSealedExact(LockedWorkflowTemplateRevision expected,
            io.saasforge.workflow.core.template.WorkflowTemplateCompilationFields compilation);

    /** PUBLISHED -> ARCHIVED CAS, preserving all authoring and publication fields. */
    boolean archiveExact(LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplateModification modification);

    Optional<WorkflowTemplate> findLatestTenantVersion(Long appId, Long tenantId, String flowCode);

    WorkflowTemplateCatalogPage page(Long appId, Long tenantId, WorkflowTemplateCatalogQuery query);

    List<WorkflowTemplateVersionItem> listVersions(Long appId, Long tenantId, String flowCode);
}
