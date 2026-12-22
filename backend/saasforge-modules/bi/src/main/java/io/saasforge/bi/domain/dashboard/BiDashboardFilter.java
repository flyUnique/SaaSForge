package io.saasforge.bi.domain.dashboard;

import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Objects;

public record BiDashboardFilter(
        String filterKey,
        String label,
        DimensionValueType valueType,
        DimensionFilterOperator operator,
        boolean required,
        BiScalar defaultValue
) {

    public BiDashboardFilter {
        BiContractSupport.requireText(filterKey, "filterKey");
        if (filterKey.length() > 64) {
            throw new IllegalArgumentException("filterKey must not exceed 64 characters");
        }
        BiContractSupport.requireText(label, "label");
        if (label.length() > 120) {
            throw new IllegalArgumentException("label must not exceed 120 characters");
        }
        Objects.requireNonNull(valueType, "valueType");
        Objects.requireNonNull(operator, "operator");
        requireDefault(valueType, operator, defaultValue);
    }

    private static void requireDefault(
            DimensionValueType valueType,
            DimensionFilterOperator operator,
            BiScalar defaultValue
    ) {
        if (defaultValue == null) {
            return;
        }
        if (operator == DimensionFilterOperator.IN
                || operator == DimensionFilterOperator.BETWEEN
                || operator == DimensionFilterOperator.IS_NULL) {
            throw new IllegalArgumentException(
                    operator + " does not accept scalar defaultValue in Dashboard definition");
        }
        BiScalarType expected = switch (valueType) {
            case STRING -> BiScalarType.STRING;
            case BOOLEAN -> BiScalarType.BOOLEAN;
            case DATE -> BiScalarType.DATE;
            case DATETIME -> BiScalarType.INSTANT;
            case INTEGER -> BiScalarType.INTEGER;
            case DECIMAL -> BiScalarType.DECIMAL;
        };
        if (defaultValue.type() != expected) {
            throw new IllegalArgumentException(
                    "defaultValue must match Dimension value type");
        }
    }
}
