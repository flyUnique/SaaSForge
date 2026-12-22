package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BiDatasetPlan(
        String planKey,
        BiDatasetVersion datasetVersion,
        Map<String, BiScalar> parameters,
        List<String> widgetKeys,
        Map<String, BiChartVersion> chartVersions,
        Map<String, BiChartDependencies> chartDependencies,
        int maximumRows,
        Long bindingId,
        String installedDigest,
        boolean validationOnly
) {

    public BiDatasetPlan(String planKey, BiDatasetVersion datasetVersion,
                         Map<String, BiScalar> parameters, List<String> widgetKeys,
                         Map<String, BiChartVersion> chartVersions,
                         Map<String, BiChartDependencies> chartDependencies) {
        this(planKey, datasetVersion, parameters, widgetKeys, chartVersions, chartDependencies,
                Objects.requireNonNull(datasetVersion, "datasetVersion").maxRows(),
                null, null, false);
    }

    public BiDatasetPlan(
            String planKey,
            BiDatasetVersion datasetVersion,
            Map<String, BiScalar> parameters,
            List<String> widgetKeys,
            Map<String, BiChartVersion> chartVersions,
            Map<String, BiChartDependencies> chartDependencies,
            int maximumRows
    ) {
        this(planKey, datasetVersion, parameters, widgetKeys, chartVersions, chartDependencies,
                maximumRows, null, null, false);
    }

    public BiDatasetPlan(
            String planKey,
            BiDatasetVersion datasetVersion,
            Map<String, BiScalar> parameters,
            List<String> widgetKeys,
            Map<String, BiChartVersion> chartVersions,
            Map<String, BiChartDependencies> chartDependencies,
            int maximumRows,
            Long bindingId,
            String installedDigest
    ) {
        this(planKey, datasetVersion, parameters, widgetKeys, chartVersions, chartDependencies,
                maximumRows, bindingId, installedDigest, false);
    }

    public BiDatasetPlan {
        Objects.requireNonNull(planKey, "planKey");
        Objects.requireNonNull(datasetVersion, "datasetVersion");
        if (maximumRows <= 0) {
            throw new IllegalArgumentException("maximumRows must be positive");
        }
        maximumRows = Math.min(maximumRows, datasetVersion.maxRows());
        if ((bindingId == null) != (installedDigest == null)) {
            throw new IllegalArgumentException(
                    "bindingId and installedDigest must be present together");
        }
        if (bindingId == null && validationOnly) {
            throw new IllegalArgumentException(
                    "validationOnly requires bindingId and installedDigest");
        }
        if (bindingId != null && bindingId <= 0) {
            throw new IllegalArgumentException("bindingId must be positive");
        }
        if (installedDigest != null && !installedDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(
                    "installedDigest must be a lowercase SHA-256 value");
        }
        parameters = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(parameters, "parameters")));
        widgetKeys = List.copyOf(Objects.requireNonNull(widgetKeys, "widgetKeys"));
        chartVersions = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(chartVersions, "chartVersions")));
        chartDependencies = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(chartDependencies, "chartDependencies")));
    }
}
