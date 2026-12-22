package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiSemanticResourceCode;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.security.SecurityContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.conflict;

/** Read-only translation of scoped owned aggregates to the shared application protocol. */
final class BiNativeSnapshotReader {
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;
    private final BiChartRepository charts;
    private final BiDashboardRepository dashboards;

    BiNativeSnapshotReader(BiDatasetRepository datasets, BiSemanticRepository semantics,
            BiChartRepository charts, BiDashboardRepository dashboards) {
        this.datasets = Objects.requireNonNull(datasets);
        this.semantics = Objects.requireNonNull(semantics);
        this.charts = charts;
        this.dashboards = dashboards;
    }

    Fact dataset(SecurityContext context, Long versionId) {
        var version = datasets.findPinnedAggregate(context.appId(), versionId).orElseThrow(() -> conflict("DATASET_MISSING"));
        var parent = datasets.find(context.appId(), version.datasetId()).orElseThrow(() -> conflict("DATASET_MISSING"));
        return fact("BI_DATASET_VERSION", parent.code(), version.datasetId(), version.versionId(), version.versionNo(),
                version.contentDigest(), version.recalculateContentDigest(), version.status(), List.of());
    }

    Fact dimension(SecurityContext context, Long versionId) {
        var version = semantics.findPinnedDimension(context.appId(), versionId).orElseThrow(() -> conflict("DIMENSION_MISSING"));
        var parent = semantics.findDimension(context.appId(), version.dimensionId()).orElseThrow(() -> conflict("DIMENSION_MISSING"));
        var dataset = dataset(context, version.datasetVersionId());
        if (!dataset.resourceId().equals(version.datasetId())) throw conflict("DEPENDENCY_PARENT_CHANGED");
        String code = new BiSemanticResourceCode(dataset.code(), parent.code()).qualifiedCode();
        return fact("BI_DIMENSION", code, version.dimensionId(), version.versionId(), version.versionNo(),
                version.contentDigest(), version.recalculateContentDigest(), version.status(), List.of(dependency(context, dataset)));
    }

    Fact metric(SecurityContext context, Long versionId) {
        var version = semantics.findPinnedMetric(context.appId(), versionId).orElseThrow(() -> conflict("METRIC_MISSING"));
        var parent = semantics.findMetric(context.appId(), version.metricId()).orElseThrow(() -> conflict("METRIC_MISSING"));
        var dataset = dataset(context, version.datasetVersionId());
        if (!dataset.resourceId().equals(version.datasetId())) throw conflict("DEPENDENCY_PARENT_CHANGED");
        String code = new BiSemanticResourceCode(dataset.code(), parent.code()).qualifiedCode();
        return fact("BI_METRIC_VERSION", code, version.metricId(), version.versionId(), version.versionNo(),
                version.contentDigest(), version.recalculateContentDigest(), version.status(), List.of(dependency(context, dataset)));
    }

    Fact chart(SecurityContext context, Long versionId) {
        var version = Objects.requireNonNull(charts).findPinnedAggregate(context.appId(), versionId).orElseThrow(() -> conflict("CHART_MISSING"));
        var parent = charts.find(context.appId(), version.chartId()).orElseThrow(() -> conflict("CHART_MISSING"));
        var dependencies = new ArrayList<NativeDependency>();
        dependencies.add(dependency(context, dataset(context, version.datasetVersionId())));
        version.dimensionBindings().forEach(value -> dependencies.add(dependency(context, dimension(context, value.dimensionVersionId()))));
        version.metricBindings().forEach(value -> dependencies.add(dependency(context, metric(context, value.metricVersionId()))));
        return fact("BI_CHART", parent.code(), version.chartId(), version.versionId(), version.versionNo(), version.contentDigest(),
                version.recalculateContentDigest(), version.status(), dependencies.stream().distinct().toList());
    }

    Fact dashboard(SecurityContext context, Long versionId) {
        var version = Objects.requireNonNull(dashboards).findPinnedAggregate(context.appId(), versionId).orElseThrow(() -> conflict("DASHBOARD_MISSING"));
        var parent = dashboards.find(context.appId(), version.dashboardId()).orElseThrow(() -> conflict("DASHBOARD_MISSING"));
        var dependencies = new ArrayList<NativeDependency>();
        version.widgets().forEach(value -> dependencies.add(dependency(context, chart(context, value.chartVersionId()))));
        version.filterBindings().forEach(value -> {
            dependencies.add(dependency(context, chart(context, value.chartVersionId())));
            if (value.dimensionVersionId() != null) dependencies.add(dependency(context, dimension(context, value.dimensionVersionId())));
        });
        return fact("BI_DASHBOARD", parent.code(), version.dashboardId(), version.versionId(), version.versionNo(), version.contentDigest(),
                version.recalculateContentDigest(), version.status(), dependencies.stream().distinct().toList());
    }

    private static NativeDependency dependency(SecurityContext context, Fact value) {
        return new NativeDependency(new ResourceKey(value.type(), new NativeMetadataOwner(MetadataScope.APP, context.appId(), null), value.code()),
                value.resourceId(), value.versionId(), new NativeMetadataRevision.Counter(value.counter()), value.digest(), true);
    }

    private static Fact fact(String type, String code, Long resourceId, Long versionId, long counter, String digest,
            String recalculated, BiVersionStatus status, List<NativeDependency> dependencies) {
        if (!digest.equals(recalculated)) throw conflict("NATIVE_CONTENT_CHANGED");
        return new Fact(type, code, resourceId, versionId, counter, digest, status, dependencies);
    }

    record Fact(String type, String code, Long resourceId, Long versionId, long counter, String digest,
                BiVersionStatus status, List<NativeDependency> dependencies) {
        Fact { dependencies = List.copyOf(dependencies); }
    }
}
