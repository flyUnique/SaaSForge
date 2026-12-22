package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import java.util.Objects;

public record ReportCellDefinition(String cellKey, ReportCellPosition position, ReportCellKind kind,
                                   ReportValueType valueType, String label, ReportScalar literal,
                                   ReportExpression expression, ReportCellStyle style) {
    public ReportCellDefinition {
        ReportDefinitionContract.requireKey(cellKey, "cellKey");
        position = Objects.requireNonNull(position, "position");
        kind = Objects.requireNonNull(kind, "kind");
        valueType = Objects.requireNonNull(valueType, "valueType");
        style = Objects.requireNonNull(style, "style");
        if (literal != null && literal.type() != valueType) throw new IllegalArgumentException("literal type must match valueType");
        if (kind == ReportCellKind.FORMULA && expression == null) throw new IllegalArgumentException("FORMULA cell requires expression");
        if (kind == ReportCellKind.VALUE && literal == null) throw new IllegalArgumentException("VALUE cell requires literal");
    }
}
