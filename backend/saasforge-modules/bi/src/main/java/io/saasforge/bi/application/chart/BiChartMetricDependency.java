package io.saasforge.bi.application.chart;

import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;

import java.util.Objects;

public record BiChartMetricDependency(
        BiMetric stable,
        BiMetricVersion version
) {

    public BiChartMetricDependency {
        Objects.requireNonNull(stable, "stable");
        Objects.requireNonNull(version, "version");
    }
}
