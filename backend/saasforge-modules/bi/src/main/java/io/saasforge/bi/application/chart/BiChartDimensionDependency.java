package io.saasforge.bi.application.chart;

import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;

import java.util.Objects;

public record BiChartDimensionDependency(
        BiDimension stable,
        BiDimensionVersion version
) {

    public BiChartDimensionDependency {
        Objects.requireNonNull(stable, "stable");
        Objects.requireNonNull(version, "version");
    }
}
