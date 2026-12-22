package io.saasforge.dataexchange.application.query;

import java.util.Map;
import java.util.Objects;

public record PublishedQueryExecutionRequest(
        Long queryVersionId,
        Map<String, Object> parameters,
        int maxRows,
        int queryTimeoutSeconds
) {

    public PublishedQueryExecutionRequest {
        Objects.requireNonNull(queryVersionId, "queryVersionId");
        if (queryVersionId <= 0) {
            throw new IllegalArgumentException("queryVersionId must be positive");
        }
        parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters"));
        if (maxRows <= 0 || maxRows > 10_000) {
            throw new IllegalArgumentException("maxRows must be between 1 and 10000");
        }
        if (queryTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("queryTimeoutSeconds must be positive");
        }
    }
}
