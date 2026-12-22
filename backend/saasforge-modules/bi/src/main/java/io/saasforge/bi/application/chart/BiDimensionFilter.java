package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.List;
import java.util.Objects;

public record BiDimensionFilter(
        Long dimensionVersionId,
        DimensionFilterOperator operator,
        List<BiScalar> values
) {

    public BiDimensionFilter {
        BiContractSupport.requirePositive(dimensionVersionId, "dimensionVersionId");
        Objects.requireNonNull(operator, "operator");
        values = List.copyOf(Objects.requireNonNull(values, "values"));
    }
}
