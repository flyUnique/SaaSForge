package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.formula.ReportValueType;

import java.util.Objects;

public record ReportDatasetFieldContract(
        String fieldKey,
        ReportValueType valueType
) {
    public ReportDatasetFieldContract {
        Objects.requireNonNull(fieldKey, "fieldKey");
        Objects.requireNonNull(valueType, "valueType");
    }
}
