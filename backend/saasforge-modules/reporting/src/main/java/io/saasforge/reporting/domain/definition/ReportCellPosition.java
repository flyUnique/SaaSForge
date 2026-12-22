package io.saasforge.reporting.domain.definition;

public record ReportCellPosition(String sheetKey, int rowIndex, int columnIndex) {
    public ReportCellPosition {
        ReportDefinitionContract.requireKey(sheetKey, "sheetKey");
        if (rowIndex < 0) throw new IllegalArgumentException("rowIndex must be non-negative");
        if (columnIndex < 0) throw new IllegalArgumentException("columnIndex must be non-negative");
    }
}
