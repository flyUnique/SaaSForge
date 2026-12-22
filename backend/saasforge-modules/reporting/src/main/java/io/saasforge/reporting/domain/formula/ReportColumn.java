package io.saasforge.reporting.domain.formula;

import java.util.Objects;

public record ReportColumn(String columnKey, ReportValueType valueType) {
    public ReportColumn {
        if (columnKey == null || !columnKey.matches("[a-z][a-z0-9_]{0,63}")) {
            throw new IllegalArgumentException("columnKey must match [a-z][a-z0-9_]{0,63}");
        }
        valueType = Objects.requireNonNull(valueType, "valueType");
        if (valueType == ReportValueType.TABLE) throw new IllegalArgumentException("table columns cannot have TABLE type");
    }
}
