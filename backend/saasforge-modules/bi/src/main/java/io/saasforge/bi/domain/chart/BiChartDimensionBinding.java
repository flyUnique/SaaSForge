package io.saasforge.bi.domain.chart;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.semantic.TimeGranularity;

import java.util.Objects;

public record BiChartDimensionBinding(
        Long dimensionVersionId,
        BiChartDimensionRole role,
        int orderNo,
        TimeGranularity timeGranularity
) {

    public BiChartDimensionBinding {
        BiContractSupport.requirePositive(dimensionVersionId, "dimensionVersionId");
        Objects.requireNonNull(role, "role");
        BiContractSupport.requireNonNegative(orderNo, "orderNo");
    }
}
