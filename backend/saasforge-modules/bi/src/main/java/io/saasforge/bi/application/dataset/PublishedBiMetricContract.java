package io.saasforge.bi.application.dataset;

import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;

import java.util.Objects;

public record PublishedBiMetricContract(
        Long metricId,
        String metricCode,
        String metricName,
        Long metricVersionId,
        int revisionNo,
        Long datasetId,
        Long datasetVersionId,
        String sourceColumn,
        MetricAggregation aggregation,
        DimensionValueType resultType,
        MetricEmptyValuePolicy emptyValuePolicy,
        String contentDigest
) {
    public PublishedBiMetricContract {
        Objects.requireNonNull(metricId, "metricId");
        Objects.requireNonNull(metricCode, "metricCode");
        Objects.requireNonNull(metricName, "metricName");
        Objects.requireNonNull(metricVersionId, "metricVersionId");
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(datasetVersionId, "datasetVersionId");
        Objects.requireNonNull(aggregation, "aggregation");
        Objects.requireNonNull(resultType, "resultType");
        Objects.requireNonNull(emptyValuePolicy, "emptyValuePolicy");
        Objects.requireNonNull(contentDigest, "contentDigest");
    }
}
