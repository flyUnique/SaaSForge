package io.saasforge.bi.application.chart;

import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record BiChartDependencies(
        BiDataset dataset,
        BiDatasetVersion datasetVersion,
        List<BiChartDimensionDependency> dimensions,
        List<BiChartMetricDependency> metrics
) {

    public BiChartDependencies {
        Objects.requireNonNull(dataset, "dataset");
        Objects.requireNonNull(datasetVersion, "datasetVersion");
        dimensions = List.copyOf(Objects.requireNonNull(dimensions, "dimensions"));
        metrics = List.copyOf(Objects.requireNonNull(metrics, "metrics"));
        requireUniqueDimensions(dimensions);
        requireUniqueMetrics(metrics);
    }

    public Optional<BiChartDimensionDependency> dimension(Long versionId) {
        return dimensions.stream().filter(value -> value.version().versionId().equals(versionId))
                .findFirst();
    }

    public Optional<BiChartMetricDependency> metric(Long versionId) {
        return metrics.stream().filter(value -> value.version().versionId().equals(versionId))
                .findFirst();
    }

    private static void requireUniqueDimensions(List<BiChartDimensionDependency> values) {
        Map<Long, BiChartDimensionDependency> unique = new LinkedHashMap<>();
        for (BiChartDimensionDependency value : values) {
            Objects.requireNonNull(value, "dimension dependency");
            if (unique.put(value.version().versionId(), value) != null) {
                throw new IllegalArgumentException("dimension dependencies must be unique");
            }
        }
    }

    private static void requireUniqueMetrics(List<BiChartMetricDependency> values) {
        Map<Long, BiChartMetricDependency> unique = new LinkedHashMap<>();
        for (BiChartMetricDependency value : values) {
            Objects.requireNonNull(value, "metric dependency");
            if (unique.put(value.version().versionId(), value) != null) {
                throw new IllegalArgumentException("metric dependencies must be unique");
            }
        }
    }
}
