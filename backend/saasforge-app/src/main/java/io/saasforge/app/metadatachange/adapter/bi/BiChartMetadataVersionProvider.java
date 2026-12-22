package io.saasforge.app.metadatachange.adapter.bi;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.bi.application.common.BiAccessPolicy;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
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

public final class BiChartMetadataVersionProvider implements MetadataVersionProvider {
    private final BiChartRepository repository;
    private final NativeMetadataVersionSupport support;
    private final BiAccessPolicy access = new BiAccessPolicy();

    public BiChartMetadataVersionProvider(BiChartRepository repository, MetadataSnapshotCodec codec) {
        this.repository = repository;
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP),
                codec.withMaximumBytes(maximumSnapshotBytes()));
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP), "CHART_PUBLISHED_VERSION", false, false, "CHART_PUBLICATION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "BI_CHART"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        access.requireControlPlane(context, BiPermissionCodes.CHART_READ);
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
    private BiChart parent(MetadataIdentity identity) {
        var parent = repository.find(identity.appId(), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !resourceId(identity).equals(parent.id())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, BiChart parent, BiChartVersion version) {
        if (!identity.appId().equals(version.appId()) || !parent.id().equals(version.chartId())
                || version.status() == BiVersionStatus.SEALED) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("audit", version.audit());
        fields.put("datasetVersionId", version.datasetVersionId());
        fields.put("chartType", version.chartType());
        fields.put("dimensionBindings", version.dimensionBindings());
        fields.put("metricBindings", version.metricBindings());
        fields.put("sort", version.sort());
        fields.put("topN", version.topN());
        fields.put("style", version.style());
        return support.revision(identity, version.versionId(), version.revisionNo(), version.audit().updatedBy(), version.audit().updatedAt(),
                version.status().name(), parent.enabled() && version.versionId().equals(parent.currentPublishedVersionId())
                        && version.status() == BiVersionStatus.PUBLISHED,
                version.versionId() + ":" + version.versionNo() + ":" + version.contentDigest() + ":" + version.audit().updatedByType() + ":" + version.audit().updatedBy(), 1, fields);
    }
}
