package io.saasforge.bi.application.release;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.chart.BiChartDimensionDependency;
import io.saasforge.bi.application.chart.BiChartMetricDependency;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** BI-owned immutable preparation graph. Every provider must have its complete native seal. */
public final class BiInstallationDependencies {
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;

    public BiInstallationDependencies(BiDatasetRepository datasets, BiSemanticRepository semantics) {
        this.datasets = Objects.requireNonNull(datasets);
        this.semantics = Objects.requireNonNull(semantics);
    }

    public ChartGraph chart(SecurityContext context, NativeInstallationReference consumer,
            BiPortableContent.Chart content, List<BiPreparedDependency> providers) {
        var exact = exact(consumer, providers);
        Set<BiPortableContent.Reference> required = new LinkedHashSet<>();
        required.add(content.dataset());
        content.dimensionBindings().forEach(binding -> required.add(binding.dimension()));
        content.metricBindings().forEach(binding -> required.add(binding.metric()));
        if (!required.equals(exact.keySet())) throw failure("DEPENDENCY_SET_MISMATCH");
        var provider = exact.get(content.dataset());
        var datasetVersion = datasets.findInstalledAggregate(context.appId(), consumer.installationId(), provider.versionId())
                .filter(value -> value.status() == BiVersionStatus.SEALED && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        datasets.findPreparedVersion(context.appId(), datasetVersion.datasetId(), provider.preparation())
                .filter(value -> value.versionId().equals(provider.versionId())).orElseThrow(() -> failure("DATASET_PREPARATION_MISMATCH"));
        var dataset = datasets.find(context.appId(), datasetVersion.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var datasetContent = datasets.findInstalledDatasetContent(context.appId(), consumer.installationId(), provider.versionId())
                .orElseThrow(() -> failure("DATASET_CONTENT_UNAVAILABLE"));
        if (!dataset.code().equals(content.dataset().resourceCode()) || !datasetContent.parent().code().equals(dataset.code())
                || datasetContent.sourceRevision() != content.dataset().revisionNo()) throw failure("DATASET_IDENTITY_MISMATCH");
        var dimensions = content.dimensionBindings().stream().map(binding -> {
            var selected = exact.get(binding.dimension());
            var version = semantics.findInstalledDimension(context.appId(), consumer.installationId(), selected.versionId())
                    .filter(value -> value.status() == BiVersionStatus.SEALED && value.contentDigest().equals(value.recalculateContentDigest()))
                    .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            semantics.findPreparedDimensionVersion(context.appId(), version.dimensionId(), selected.preparation())
                    .filter(value -> value.versionId().equals(version.versionId())).orElseThrow(() -> failure("DIMENSION_PREPARATION_MISMATCH"));
            var parent = semantics.findDimension(context.appId(), version.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            var authored = semantics.findInstalledDimensionContent(context.appId(), consumer.installationId(), version.versionId())
                    .orElseThrow(() -> failure("DIMENSION_CONTENT_UNAVAILABLE"));
            if (!version.datasetVersionId().equals(datasetVersion.versionId()) || !parent.datasetId().equals(dataset.id())
                    || !binding.dimension().resourceCode().equals(dataset.code()+"."+parent.code())
                    || !authored.parent().code().equals(parent.code()) || authored.sourceRevision()!=binding.dimension().revisionNo()
                    || !authored.dataset().equals(content.dataset())) throw failure("DIMENSION_IDENTITY_MISMATCH");
            return new BiChartDimensionDependency(parent, version);
        }).distinct().toList();
        var metrics = content.metricBindings().stream().map(binding -> {
            var selected = exact.get(binding.metric());
            var version = semantics.findInstalledMetric(context.appId(), consumer.installationId(), selected.versionId())
                    .filter(value -> value.status() == BiVersionStatus.SEALED && value.contentDigest().equals(value.recalculateContentDigest()))
                    .orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            semantics.findPreparedMetricVersion(context.appId(), version.metricId(), selected.preparation())
                    .filter(value -> value.versionId().equals(version.versionId())).orElseThrow(() -> failure("METRIC_PREPARATION_MISMATCH"));
            var parent = semantics.findMetric(context.appId(), version.metricId()).orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            var authored = semantics.findInstalledMetricContent(context.appId(), consumer.installationId(), version.versionId())
                    .orElseThrow(() -> failure("METRIC_CONTENT_UNAVAILABLE"));
            if (!version.datasetVersionId().equals(datasetVersion.versionId()) || !parent.datasetId().equals(dataset.id())
                    || !binding.metric().resourceCode().equals(dataset.code()+"."+parent.code())
                    || !authored.parent().code().equals(parent.code()) || authored.sourceRevision()!=binding.metric().revisionNo()
                    || !authored.dataset().equals(content.dataset())) throw failure("METRIC_IDENTITY_MISMATCH");
            return new BiChartMetricDependency(parent, version);
        }).distinct().toList();
        return new ChartGraph(new BiChartDependencies(dataset,datasetVersion,dimensions,metrics),
                exact.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey,entry -> entry.getValue().versionId())));
    }

    public record ChartGraph(BiChartDependencies graph,Map<BiPortableContent.Reference,Long> versions) {
        public ChartGraph { Objects.requireNonNull(graph); versions=Map.copyOf(versions); }
    }

    public ChartGraph nativeChart(SecurityContext context,BiPortableContent.Chart content,List<BiNativeDependency> providers) {
        Map<BiPortableContent.Reference,Long> exact=new LinkedHashMap<>();
        for (var provider:List.copyOf(providers)) if (exact.putIfAbsent(provider.source(),provider.versionId())!=null) throw failure("DEPENDENCY_SET_MISMATCH");
        Set<BiPortableContent.Reference> required=new LinkedHashSet<>();
        required.add(content.dataset());
        content.dimensionBindings().forEach(binding -> required.add(binding.dimension()));
        content.metricBindings().forEach(binding -> required.add(binding.metric()));
        if (!required.equals(exact.keySet())) throw failure("DEPENDENCY_SET_MISMATCH");
        var datasetVersion=datasets.findPinnedAggregate(context.appId(),exact.get(content.dataset()))
                .filter(value -> executable(value.status()) && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var dataset=datasets.find(context.appId(),datasetVersion.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        if (!dataset.code().equals(content.dataset().resourceCode())) throw failure("DATASET_IDENTITY_MISMATCH");
        var dimensions=content.dimensionBindings().stream().map(binding -> {
            var version=semantics.findPinnedDimension(context.appId(),exact.get(binding.dimension()))
                    .filter(value -> executable(value.status()) && value.contentDigest().equals(value.recalculateContentDigest()))
                    .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            var parent=semantics.findDimension(context.appId(),version.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            if (!parent.datasetId().equals(dataset.id()) || !version.datasetVersionId().equals(datasetVersion.versionId())
                    || !binding.dimension().resourceCode().equals(dataset.code()+"."+parent.code())) throw failure("DIMENSION_IDENTITY_MISMATCH");
            return new BiChartDimensionDependency(parent,version);
        }).distinct().toList();
        var metrics=content.metricBindings().stream().map(binding -> {
            var version=semantics.findPinnedMetric(context.appId(),exact.get(binding.metric()))
                    .filter(value -> executable(value.status()) && value.contentDigest().equals(value.recalculateContentDigest()))
                    .orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            var parent=semantics.findMetric(context.appId(),version.metricId()).orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            if (!parent.datasetId().equals(dataset.id()) || !version.datasetVersionId().equals(datasetVersion.versionId())
                    || !binding.metric().resourceCode().equals(dataset.code()+"."+parent.code())) throw failure("METRIC_IDENTITY_MISMATCH");
            return new BiChartMetricDependency(parent,version);
        }).distinct().toList();
        return new ChartGraph(new BiChartDependencies(dataset,datasetVersion,dimensions,metrics),exact);
    }

    private static boolean executable(BiVersionStatus status) { return status==BiVersionStatus.PUBLISHED || status==BiVersionStatus.ARCHIVED; }

    public static Map<BiPortableContent.Reference, BiPreparedDependency> exact(NativeInstallationReference consumer, List<BiPreparedDependency> providers) {
        Map<BiPortableContent.Reference, BiPreparedDependency> exact = new LinkedHashMap<>();
        for (var provider : List.copyOf(providers)) {
            if (!consumer.installationId().equals(provider.preparation().installationId())
                    || consumer.planRevision()!=provider.preparation().planRevision()
                    || exact.putIfAbsent(provider.source(),provider)!=null) throw failure("DEPENDENCY_SET_MISMATCH");
        }
        return Map.copyOf(exact);
    }

    private static IllegalStateException failure(String code) { return new IllegalStateException("BI_INSTALLATION_"+code); }
}
