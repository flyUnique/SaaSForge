package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.formula.ReportValueType;

import java.util.Objects;

public record ReportDatasetParameterContract(
        String parameterKey,
        ReportValueType valueType,
        boolean required
) {
    public ReportDatasetParameterContract {
        Objects.requireNonNull(parameterKey, "parameterKey");
        Objects.requireNonNull(valueType, "valueType");
    }
}
