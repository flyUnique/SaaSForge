package io.saasforge.reporting.application.port;

import java.util.List;
import java.util.Objects;

public record ReportDatasetContract(
        Long datasetId,
        String datasetCode,
        String datasetName,
        Long datasetVersionId,
        int revisionNo,
        String contentDigest,
        int maximumRows,
        List<ReportDatasetParameterContract> inputParameters,
        List<ReportDatasetFieldContract> outputFields
) {
    public ReportDatasetContract {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(datasetCode, "datasetCode");
        Objects.requireNonNull(datasetName, "datasetName");
        Objects.requireNonNull(datasetVersionId, "datasetVersionId");
        Objects.requireNonNull(contentDigest, "contentDigest");
        if (maximumRows <= 0) {
            throw new IllegalArgumentException("maximumRows must be positive");
        }
        inputParameters = List.copyOf(Objects.requireNonNull(inputParameters, "inputParameters"));
        outputFields = List.copyOf(Objects.requireNonNull(outputFields, "outputFields"));
        if (outputFields.isEmpty()) {
            throw new IllegalArgumentException("outputFields must not be empty");
        }
    }
}
