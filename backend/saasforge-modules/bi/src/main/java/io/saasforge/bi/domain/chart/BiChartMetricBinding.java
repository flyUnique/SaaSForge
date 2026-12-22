package io.saasforge.bi.domain.chart;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Objects;

public record BiChartMetricBinding(
        Long metricVersionId,
        BiChartMetricRole role,
        int orderNo
) {

    public BiChartMetricBinding {
        BiContractSupport.requirePositive(metricVersionId, "metricVersionId");
        Objects.requireNonNull(role, "role");
        BiContractSupport.requireNonNegative(orderNo, "orderNo");
    }
}
