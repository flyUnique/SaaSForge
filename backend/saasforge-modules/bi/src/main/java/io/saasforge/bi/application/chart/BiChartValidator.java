package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiDependencyAdmission;

import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class BiChartValidator {

    private static final int MAX_ISSUES = 100;

    private final Clock clock;

    public BiChartValidator(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public BiValidationResult validate(BiChart stable, BiChartVersion version, BiChartDependencies dependencies) {
        return validate(stable, version, dependencies, BiDependencySelection.CURRENT);
    }

    public BiValidationResult validate(
            BiChart stable,
            BiChartVersion version,
            BiChartDependencies dependencies,
            BiDependencyAdmission selection
    ) {
        Objects.requireNonNull(stable, "stable");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(dependencies, "dependencies");
        Issues issues = new Issues();
        validateIdentity(stable, version, dependencies, selection, issues);
        validateDependencies(version, dependencies, selection, issues);
        validateMatrix(version, dependencies, issues);
        validateSort(version, issues);
        if (version.topN() != null && (version.topN() <= 0 || version.topN() > 1_000)) {
            issues.add("BI_CHART_POINT_LIMIT", "Chart point limit is invalid", "topN");
        }
        if (version.chartType() == BiChartType.TABLE
                && version.topN() != null && version.topN() > 100) {
            issues.add("BI_CHART_POINT_LIMIT", "Chart point limit is invalid", "topN");
        }
        if (!version.recalculateContentDigest().equals(version.contentDigest())) {
            issues.add("BI_CHART_DIGEST_INVALID", "Chart definition digest is invalid", "digest");
        }
        return new BiValidationResult(
                issues.values().isEmpty(), version.contentDigest(),
                issues.values(), clock.instant());
    }

    private static void validateIdentity(
            BiChart stable,
            BiChartVersion version,
            BiChartDependencies dependencies,
            BiDependencyAdmission selection,
            Issues issues
    ) {
        if (!stable.id().equals(version.chartId())
                || !stable.appId().equals(version.appId())) {
            issues.add("BI_CHART_DEPENDENCY_CHANGED",
                    "Chart ownership has changed", "chart");
        }
        if (!version.appId().equals(dependencies.dataset().appId())
                || !version.appId().equals(dependencies.datasetVersion().appId())
                || !version.datasetVersionId().equals(dependencies.datasetVersion().versionId())
                || !dependencies.dataset().id().equals(
                        dependencies.datasetVersion().datasetId())
                || !selection.accepts(dependencies.dataset().enabled(), dependencies.dataset().currentPublishedVersionId(),
                        version.datasetVersionId(), dependencies.datasetVersion().status())) {
            issues.add("BI_CHART_DATASET_CHANGED",
                    "Chart Dataset dependency has changed", "dataset");
        }
    }

    private static void validateDependencies(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            BiDependencyAdmission selection,
            Issues issues
    ) {
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            BiChartDimensionDependency dependency = dependencies
                    .dimension(binding.dimensionVersionId()).orElse(null);
            if (dependency == null || !currentDimension(chart, dependency, selection)) {
                issues.add("BI_CHART_DEPENDENCY_CHANGED",
                        "Chart Dimension dependency has changed", "dimensions");
                continue;
            }
            BiDimensionVersion version = dependency.version();
            if (version.semanticType() == DimensionSemanticType.TIME) {
                if (binding.timeGranularity() == null
                        || !version.timeGranularities().contains(binding.timeGranularity())) {
                    issues.add("BI_CHART_TIME_GRANULARITY_INVALID",
                            "Chart time granularity is invalid", "dimensions");
                }
            } else if (binding.timeGranularity() != null) {
                issues.add("BI_CHART_TIME_GRANULARITY_INVALID",
                        "Chart time granularity is invalid", "dimensions");
            }
        }
        for (BiChartMetricBinding binding : chart.metricBindings()) {
            BiChartMetricDependency dependency = dependencies
                    .metric(binding.metricVersionId()).orElse(null);
            if (dependency == null || !currentMetric(chart, dependency, selection)) {
                issues.add("BI_CHART_DEPENDENCY_CHANGED",
                        "Chart Metric dependency has changed", "metrics");
            }
        }
    }

    private static boolean currentDimension(
            BiChartVersion chart,
            BiChartDimensionDependency dependency,
            BiDependencyAdmission selection
    ) {
        return dependency.stable().appId().equals(chart.appId())
                && dependency.version().appId().equals(chart.appId())
                && dependency.stable().id().equals(dependency.version().dimensionId())
                && dependency.stable().datasetId().equals(
                        dependency.version().datasetId())
                && dependency.version().datasetVersionId().equals(chart.datasetVersionId())
                && selection.accepts(dependency.stable().enabled(), dependency.stable().currentPublishedVersionId(),
                        dependency.version().versionId(), dependency.version().status())
                && dependency.version().contentDigest().equals(dependency.version().recalculateContentDigest());
    }

    private static boolean currentMetric(
            BiChartVersion chart,
            BiChartMetricDependency dependency,
            BiDependencyAdmission selection
    ) {
        return dependency.stable().appId().equals(chart.appId())
                && dependency.version().appId().equals(chart.appId())
                && dependency.stable().id().equals(dependency.version().metricId())
                && dependency.stable().datasetId().equals(dependency.version().datasetId())
                && dependency.version().datasetVersionId().equals(chart.datasetVersionId())
                && selection.accepts(dependency.stable().enabled(), dependency.stable().currentPublishedVersionId(),
                        dependency.version().versionId(), dependency.version().status())
                && dependency.version().contentDigest().equals(dependency.version().recalculateContentDigest());
    }

    private static void validateMatrix(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            Issues issues
    ) {
        long category = chart.dimensionBindings().stream()
                .filter(value -> value.role() == BiChartDimensionRole.CATEGORY).count();
        long series = chart.dimensionBindings().stream()
                .filter(value -> value.role() == BiChartDimensionRole.SERIES).count();
        long dimensionTable = chart.dimensionBindings().stream()
                .filter(value -> value.role() == BiChartDimensionRole.TABLE_COLUMN).count();
        long value = chart.metricBindings().stream()
                .filter(item -> item.role() == BiChartMetricRole.VALUE).count();
        long metricTable = chart.metricBindings().stream()
                .filter(item -> item.role() == BiChartMetricRole.TABLE_COLUMN).count();
        boolean invalid = switch (chart.chartType()) {
            case KPI -> !chart.dimensionBindings().isEmpty() || value != 1
                    || metricTable != 0 || chart.metricBindings().size() != 1
                    || chart.topN() != null || chart.style().legend();
            case TABLE -> category != 0 || series != 0 || value != 0
                    || dimensionTable + metricTable == 0
                    || dimensionTable + metricTable > 64;
            case LINE, AREA, BAR, STACKED_BAR -> category != 1 || series > 1
                    || dimensionTable != 0 || value < 1 || metricTable != 0;
            case PIE, DONUT -> category != 1 || series != 0 || dimensionTable != 0
                    || value != 1 || metricTable != 0 || chart.metricBindings().size() != 1;
        };
        if (invalid) {
            issues.add("BI_CHART_BINDING_INVALID",
                    "Chart bindings are incompatible with the chart type", "bindings");
        }
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            BiDimensionVersion version = dependencies.dimension(binding.dimensionVersionId())
                    .map(BiChartDimensionDependency::version).orElse(null);
            if (version == null) {
                continue;
            }
            boolean roleInvalid = switch (binding.role()) {
                case CATEGORY -> version.semanticType() != DimensionSemanticType.CATEGORY
                        && version.semanticType() != DimensionSemanticType.TIME;
                case SERIES -> version.semanticType() != DimensionSemanticType.CATEGORY;
                case TABLE_COLUMN -> false;
            };
            if (roleInvalid) {
                issues.add("BI_CHART_BINDING_INVALID",
                        "Chart Dimension role is incompatible", "dimensions");
            }
        }
    }

    private static void validateSort(BiChartVersion chart, Issues issues) {
        if (chart.sort() == null) {
            return;
        }
        boolean invalid = chart.sort().target() == BiChartSortTarget.DIMENSION
                ? chart.sort().bindingOrder() >= chart.dimensionBindings().size()
                : chart.sort().bindingOrder() >= chart.metricBindings().size();
        if (invalid) {
            issues.add("BI_CHART_SORT_INVALID", "Chart sort is invalid", "sort");
        }
    }

    private static final class Issues {
        private final List<BiValidationIssue> values = new ArrayList<>();

        void add(String code, String message, String path) {
            if (values.size() < MAX_ISSUES) {
                values.add(new BiValidationIssue(code, message, path));
            }
        }

        List<BiValidationIssue> values() {
            return List.copyOf(values);
        }
    }
}
