package io.saasforge.dataexchange.application.query;

import java.util.Map;
import java.util.Objects;

/** Bounded streaming export of an approved query; rows are never accumulated in memory. */
public record PublishedQueryExportRequest(Long queryVersionId, Map<String, Object> parameters,
        int maxRows, int queryTimeoutSeconds) {
    public PublishedQueryExportRequest {
        if (queryVersionId == null || queryVersionId <= 0) throw new IllegalArgumentException("queryVersionId must be positive");
        parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters"));
        if (maxRows <= 0 || maxRows > 500_000) throw new IllegalArgumentException("export maxRows must be between 1 and 500000");
        if (queryTimeoutSeconds <= 0) throw new IllegalArgumentException("queryTimeoutSeconds must be positive");
    }
}
