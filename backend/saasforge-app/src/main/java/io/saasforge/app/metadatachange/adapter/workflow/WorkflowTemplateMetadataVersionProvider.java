package io.saasforge.app.metadatachange.adapter.workflow;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class WorkflowTemplateMetadataVersionProvider implements MetadataVersionProvider {
    private final WorkflowTemplateRepository templates;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public WorkflowTemplateMetadataVersionProvider(WorkflowTemplateRepository templates, MetadataSnapshotCodec codec) {
        this.templates = templates;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.EXPLICIT_REVISION, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "WORKFLOW_TEMPLATE_START_REFERENCE", false, false, "WORKFLOW_START_PINS_EXPLICIT_TEMPLATE", null);
    }
    @Override public String resourceType() { return "WORKFLOW_TEMPLATE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "workflow:template:edit");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = templates.findExactHistory(identity.appId(), identity.tenantId(), identity.resourceKey(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = templates.pageExactHistory(identity.appId(), identity.tenantId(), identity.resourceKey(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), templates.countExactHistory(identity.appId(), identity.tenantId(), identity.resourceKey()));
    }
    private WorkflowTemplate parent(MetadataIdentity identity) {
        var parent = templates.findExactLatest(identity.appId(), identity.tenantId(), identity.resourceKey(), false).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !Objects.equals(identity.tenantId(), parent.tenantId()) || !identity.resourceKey().equals(parent.flowCode())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, WorkflowTemplate parent, WorkflowTemplateRepository.HistoryRevision row) {
        var version = row.template();
        if (!identity.appId().equals(version.appId()) || !Objects.equals(identity.tenantId(), version.tenantId())
                || !identity.resourceKey().equals(version.flowCode())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("flowName", version.flowName());
        fields.put("flowMode", version.flowMode());
        fields.put("serviceScope", version.serviceScope());
        fields.put("nodes", version.nodes());
        fields.put("templateConfig", version.templateConfig());
        fields.put("graphDefinition", version.graphDefinition());
        fields.put("compiledPayload", version.compiledPayload());
        fields.put("description", version.description());
        boolean published = version.status() == io.saasforge.workflow.core.WorkflowTemplateStatus.PUBLISHED;
        return support.revision(identity, version.id(), version.version(), published ? row.publishedBy() : null,
                published ? version.publishedAt() : row.updatedAt(), version.status().name(),
                templates.findExactLatest(identity.appId(), identity.tenantId(), identity.resourceKey(), true)
                        .map(active -> active.id().equals(version.id())).orElse(false),
                version.id() + ":" + row.rowVersionNo() + ":" + support.snapshot(1, fields).digest(), 1, fields);
    }
}
