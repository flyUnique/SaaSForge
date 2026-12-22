package io.saasforge.reporting.domain.formula;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ReportTable(List<ReportColumn> columns, List<ReportRow> rows,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Integer rowCount) {
    public ReportTable(List<ReportColumn> columns, List<ReportRow> rows) {
        this(columns, rows, null);
    }

    public ReportTable {
        columns = List.copyOf(Objects.requireNonNull(columns, "columns"));
        rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        if (rowCount != null && rowCount < rows.size()) {
            throw new IllegalArgumentException("rowCount must cover the available rows");
        }
        Set<String> columnKeys = new HashSet<>();
        for (ReportColumn column : columns) {
            if (!columnKeys.add(Objects.requireNonNull(column, "column").columnKey())) {
                throw new IllegalArgumentException("duplicate columnKey: " + column.columnKey());
            }
        }
        for (ReportRow row : rows) {
            Objects.requireNonNull(row, "row");
            if (!row.values().keySet().equals(columnKeys)) {
                throw new IllegalArgumentException("row values must match declared columns");
            }
            for (ReportColumn column : columns) {
                if (row.values().get(column.columnKey()).type() != ReportValueType.NULL
                        && row.values().get(column.columnKey()).type() != column.valueType()) {
                    throw new IllegalArgumentException("row value type must match column type: " + column.columnKey());
                }
            }
        }
    }
}
