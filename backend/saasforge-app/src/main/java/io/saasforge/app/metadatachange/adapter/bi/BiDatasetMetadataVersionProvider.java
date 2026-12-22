package io.saasforge.app.metadatachange.adapter.bi;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.bi.application.common.BiAccessPolicy;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class BiDatasetMetadataVersionProvider implements MetadataVersionProvider {
    private final BiDatasetRepository repository;
    private final NativeMetadataVersionSupport support;
    private final BiAccessPolicy access = new BiAccessPolicy();

    public BiDatasetMetadataVersionProvider(BiDatasetRepository repository, MetadataSnapshotCodec codec) {
        this.repository = repository;
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP),
                codec.withMaximumBytes(maximumSnapshotBytes()));
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP), "DATASET_PUBLISHED_VERSION", false, false, "DATASET_PUBLICATION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "BI_DATASET"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        access.requireControlPlane(context, BiPermissionCodes.DATASET_READ);
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = repository.findPinnedAggregate(identity.appId(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!revisionId.equals(version.versionId())) throw notFound();
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = repository.pageVersions(identity.appId(), parent.id(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(),
                repository.countVersions(identity.appId(), parent.id()));
    }
    private BiDataset parent(MetadataIdentity identity) {
        var parent = repository.find(identity.appId(), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !resourceId(identity).equals(parent.id())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, BiDataset parent, BiDatasetVersion version) {
        if (!identity.appId().equals(version.appId()) || !parent.id().equals(version.datasetId())
                || version.status() == BiVersionStatus.SEALED) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("audit", version.audit());
        fields.put("exchangeQueryId", version.exchangeQueryId());
        fields.put("exchangeQueryVersionId", version.exchangeQueryVersionId());
        fields.put("exchangeQueryDigest", version.exchangeQueryDigest());
        fields.put("exchangeDataSourceId", version.exchangeDataSourceId());
        fields.put("exchangeDataSourceVersionId", version.exchangeDataSourceVersionId());
        fields.put("exchangeDataSourceDigest", version.exchangeDataSourceDigest());
        fields.put("parameterSchemaSnapshot", version.parameterSchemaSnapshot());
        fields.put("outputSchemaSnapshot", version.outputSchemaSnapshot());
        fields.put("parameterBindings", version.parameterBindings());
        fields.put("dataScopeResourceCode", version.dataScopeResourceCode());
        fields.put("dataScopeEnforcement", version.dataScopeEnforcement());
        fields.put("querySecurityScopeContractDigest", version.querySecurityScopeContractDigest());
        fields.put("maxRows", version.maxRows());
        fields.put("queryTimeoutSeconds", version.queryTimeoutSeconds());
        fields.put("cacheTtlSeconds", version.cacheTtlSeconds());
        return support.revision(identity, version.versionId(), version.revisionNo(), version.audit().updatedBy(), version.audit().updatedAt(),
                version.status().name(), parent.enabled() && version.versionId().equals(parent.currentPublishedVersionId())
                        && version.status() == BiVersionStatus.PUBLISHED,
                version.versionId() + ":" + version.versionNo() + ":" + version.contentDigest() + ":" + version.audit().updatedByType() + ":" + version.audit().updatedBy(), 1, fields);
    }
}
