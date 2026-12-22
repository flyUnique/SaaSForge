package io.saasforge.app.metadatachange.adapter.contract;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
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

public final class ContractTemplateMetadataVersionProvider implements MetadataVersionProvider {
    private final ContractTemplateRepository templates;
    private final ContractTemplateVersionRepository versions;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public ContractTemplateMetadataVersionProvider(ContractTemplateRepository templates, ContractTemplateVersionRepository versions, MetadataSnapshotCodec codec) {
        this.templates = templates;
        this.versions = versions;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.EXPLICIT_REVISION, java.util.Set.of(MetadataScope.APP), "CONTRACT_TEMPLATE_REFERENCE", false, false, "CONTRACT_TEMPLATE_REFERENCE_IS_EXPLICIT", null);
    }
    @Override public String resourceType() { return "CONTRACT_TEMPLATE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "contract:template:read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = versions.findById(identity.appId(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = versions.findPage(identity.appId(), parent.id(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), versions.count(identity.appId(), parent.id()));
    }
    private ContractTemplate parent(MetadataIdentity identity) {
        var parent = templates.findById(identity.appId(), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !resourceId(identity).equals(parent.id())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, ContractTemplate parent, ContractTemplateVersion row) {
        var version = row;
        if (!identity.appId().equals(version.appId()) || !parent.id().equals(version.templateId())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("versionName", version.versionName());
        fields.put("documentTemplateId", version.documentTemplateId());
        fields.put("documentRevisionId", version.documentRevisionId());
        fields.put("documentMappingId", version.documentMappingId());
        fields.put("variableSchema", version.variableSchema());
        fields.put("signerSchema", version.signerSchema());
        fields.put("signFieldSchema", version.signFieldSchema());
        fields.put("sampleData", version.sampleData());
        fields.put("changeSummary", version.changeSummary());
        fields.put("signingPolicy", version.signingPolicy());
        fields.put("signingOptions", version.signingOptions());
        return support.revision(identity, version.id(), version.versionNo(), version.updatedBy(), version.updatedAt(), version.status().name(),
                parent.status() == ContractTemplateStatus.ACTIVE && version.id().equals(parent.currentPublishedVersionId())
                        && version.status() == ContractTemplateVersionStatus.PUBLISHED,
                version.id() + ":" + version.rowVersionNo() + ":" + support.snapshot(1, fields).digest(), 1, fields);
    }
}
