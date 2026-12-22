package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import java.util.Objects;

public record ReportParameterDefinition(String parameterKey, ReportValueType valueType, boolean required,
                                        ReportScalar defaultValue) {
    public ReportParameterDefinition {
        ReportDefinitionContract.requireKey(parameterKey, "parameterKey");
        valueType = Objects.requireNonNull(valueType, "valueType");
        if (valueType == ReportValueType.TABLE) throw new IllegalArgumentException("parameter valueType cannot be TABLE");
        if (defaultValue != null && defaultValue.type() != valueType) throw new IllegalArgumentException("defaultValue type must match valueType");
    }
}
