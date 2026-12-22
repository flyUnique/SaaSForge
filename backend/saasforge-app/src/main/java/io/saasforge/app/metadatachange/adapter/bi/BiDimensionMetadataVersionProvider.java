package io.saasforge.app.metadatachange.adapter.bi;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.bi.application.common.BiAccessPolicy;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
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

public final class BiDimensionMetadataVersionProvider implements MetadataVersionProvider {
    private final BiSemanticRepository repository;
    private final NativeMetadataVersionSupport support;
    private final BiAccessPolicy access = new BiAccessPolicy();

    public BiDimensionMetadataVersionProvider(BiSemanticRepository repository, MetadataSnapshotCodec codec) {
        this.repository = repository;
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP),
                codec.withMaximumBytes(maximumSnapshotBytes()));
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE, java.util.Set.of(MetadataScope.APP), "SEMANTIC_DIMENSION_CATALOG", false, false, "DIMENSION_CATALOG_IS_NOT_EXECUTABLE", null);
    }
    @Override public String resourceType() { return "BI_DIMENSION"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        access.requireControlPlane(context, BiPermissionCodes.SEMANTIC_READ);
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = repository.findPinnedDimension(identity.appId(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!revisionId.equals(version.versionId())) throw notFound();
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = repository.pageDimensionVersions(identity.appId(), parent.id(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(),
                repository.countDimensionVersions(identity.appId(), parent.id()));
    }
    private BiDimension parent(MetadataIdentity identity) {
        var parent = repository.findDimension(identity.appId(), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !resourceId(identity).equals(parent.id())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, BiDimension parent, BiDimensionVersion version) {
        if (!identity.appId().equals(version.appId()) || !parent.id().equals(version.dimensionId())
                || version.status() == BiVersionStatus.SEALED) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("audit", version.audit());
        fields.put("datasetId", version.datasetId());
        fields.put("datasetVersionId", version.datasetVersionId());
        fields.put("sourceColumn", version.sourceColumn());
        fields.put("valueType", version.valueType());
        fields.put("semanticType", version.semanticType());
        fields.put("timeGranularities", version.timeGranularities());
        fields.put("analysisTimeZone", version.analysisTimeZone());
        fields.put("temporalSemantics", version.temporalSemantics());
        fields.put("allowedFilterOperators", version.allowedFilterOperators());
        fields.put("nullLabel", version.nullLabel());
        fields.put("displayFormat", version.displayFormat());
        fields.put("defaultSort", version.defaultSort());
        return support.revision(identity, version.versionId(), version.revisionNo(), version.audit().updatedBy(), version.audit().updatedAt(),
                version.status().name(), parent.enabled() && version.versionId().equals(parent.currentPublishedVersionId())
                        && version.status() == BiVersionStatus.PUBLISHED,
                version.versionId() + ":" + version.versionNo() + ":" + version.contentDigest() + ":" + version.audit().updatedByType() + ":" + version.audit().updatedBy(), 1, fields);
    }
}
