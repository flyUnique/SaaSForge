package io.saasforge.reporting.application.port;

import io.saasforge.bi.application.port.BiScalar;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportDatasetLoadRequest(
        Long datasetVersionId,
        Map<String, BiScalar> parameters,
        boolean forceRefresh,
        int maximumRows,
        Long routeBindingId
) {
    public ReportDatasetLoadRequest(Long datasetVersionId, Map<String, BiScalar> parameters,
                                    boolean forceRefresh, int maximumRows) {
        this(datasetVersionId, parameters, forceRefresh, maximumRows, null);
    }

    public ReportDatasetLoadRequest(Long datasetVersionId, Map<String, BiScalar> parameters,
                                    boolean forceRefresh) {
        this(datasetVersionId, parameters, forceRefresh, Integer.MAX_VALUE);
    }

    public ReportDatasetLoadRequest {
        Objects.requireNonNull(datasetVersionId, "datasetVersionId");
        if (maximumRows <= 0) {
            throw new IllegalArgumentException("maximumRows must be positive");
        }
        if (routeBindingId != null && routeBindingId <= 0) {
            throw new IllegalArgumentException("routeBindingId must be positive");
        }
        parameters = Map.copyOf(new LinkedHashMap<>(
                Objects.requireNonNull(parameters, "parameters")));
    }
}
