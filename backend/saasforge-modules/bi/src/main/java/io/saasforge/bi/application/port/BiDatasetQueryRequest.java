package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record BiDatasetQueryRequest(
        Long datasetVersionId,
        Long queryVersionId,
        Long bindingId,
        Map<String, BiScalar> parameters,
        int maxRows,
        int queryTimeoutSeconds,
        boolean validationOnly
) {

    public BiDatasetQueryRequest(
            Long datasetVersionId,
            Long queryVersionId,
            Map<String, BiScalar> parameters,
            int maxRows,
            int queryTimeoutSeconds
    ) {
        this(datasetVersionId, queryVersionId, null, parameters, maxRows,
                queryTimeoutSeconds, false);
    }

    public BiDatasetQueryRequest(
            Long datasetVersionId,
            Long queryVersionId,
            Long bindingId,
            Map<String, BiScalar> parameters,
            int maxRows,
            int queryTimeoutSeconds
    ) {
        this(datasetVersionId, queryVersionId, bindingId, parameters, maxRows,
                queryTimeoutSeconds, false);
    }

    public BiDatasetQueryRequest {
        BiContractSupport.requirePositive(datasetVersionId, "datasetVersionId");
        BiContractSupport.requirePositive(queryVersionId, "queryVersionId");
        if (bindingId != null) {
            BiContractSupport.requirePositive(bindingId, "bindingId");
        } else if (validationOnly) {
            throw new IllegalArgumentException("validationOnly requires bindingId");
        }
        Objects.requireNonNull(parameters, "parameters");
        LinkedHashMap<String, BiScalar> copy = new LinkedHashMap<>();
        parameters.forEach((name, value) -> {
            BiContractSupport.requireText(name, "parameter name");
            if (name.startsWith("__")) {
                throw new IllegalArgumentException(
                        "caller must not supply system Query parameters");
            }
            copy.put(name, Objects.requireNonNull(value, "parameter scalar"));
        });
        parameters = Collections.unmodifiableMap(copy);
        BiContractSupport.requirePositive(maxRows, "maxRows");
        BiContractSupport.requirePositive(queryTimeoutSeconds, "queryTimeoutSeconds");
    }
}
