package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiDependencyAdmission;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public record BiDashboardDependencies(
        List<BiDashboardChartDependency> charts,
        int uniqueDatasetVersionCount
) {

    public BiDashboardDependencies {
        charts = List.copyOf(Objects.requireNonNull(charts, "charts"));
        if (uniqueDatasetVersionCount < 0) {
            throw new IllegalArgumentException(
                    "uniqueDatasetVersionCount must not be negative");
        }
        if (uniqueDatasetVersionCount == 0 && !charts.isEmpty()) {
            Set<Long> datasets = charts.stream()
                    .map(value -> value.chartDependencies().datasetVersion().versionId())
                    .collect(Collectors.toSet());
            uniqueDatasetVersionCount = datasets.size();
        }
    }

    public static BiDashboardDependencies empty() {
        return new BiDashboardDependencies(List.of(), 0);
    }

    public static BiDashboardDependencies withDatasetCount(int count) {
        return new BiDashboardDependencies(List.of(), count);
    }

    public Optional<BiDashboardChartDependency> chart(Long chartVersionId) {
        return charts.stream()
                .filter(value -> value.chartVersion().versionId().equals(chartVersionId))
                .findFirst();
    }

    boolean dependencyDrift(BiDependencyAdmission selection) {
        Objects.requireNonNull(selection, "selection");
        for (BiDashboardChartDependency dependency : charts) {
            BiChart stable = dependency.chart();
            BiChartVersion version = dependency.chartVersion();
            if (!stable.appId().equals(version.appId()) || !stable.id().equals(version.chartId())
                    || !selection.accepts(stable.enabled(), stable.currentPublishedVersionId(), version.versionId(), version.status())) {
                return true;
            }
        }
        return false;
    }

    public record BiDashboardChartDependency(
            BiChart chart,
            BiChartVersion chartVersion,
            BiChartDependencies chartDependencies
    ) {

        public BiDashboardChartDependency {
            Objects.requireNonNull(chart, "chart");
            Objects.requireNonNull(chartVersion, "chartVersion");
            Objects.requireNonNull(chartDependencies, "chartDependencies");
        }
    }
}
