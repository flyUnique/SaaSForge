package io.saasforge.bi.application.dataset;

import java.util.List;
import java.util.Objects;

public record PublishedBiDatasetContract(
        Long datasetId,
        String datasetCode,
        String datasetName,
        Long datasetVersionId,
        int revisionNo,
        String contentDigest,
        int maximumRows,
        List<InputParameter> inputParameters,
        List<OutputField> outputFields
) {
    public PublishedBiDatasetContract {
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

    public record InputParameter(String parameterKey, String valueType, boolean required) {
        public InputParameter {
            Objects.requireNonNull(parameterKey, "parameterKey");
            Objects.requireNonNull(valueType, "valueType");
        }
    }

    public record OutputField(String fieldKey, String valueType) {
        public OutputField {
            Objects.requireNonNull(fieldKey, "fieldKey");
            Objects.requireNonNull(valueType, "valueType");
        }
    }
}
