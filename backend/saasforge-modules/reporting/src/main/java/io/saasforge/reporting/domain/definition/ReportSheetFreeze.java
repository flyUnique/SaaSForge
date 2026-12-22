package io.saasforge.reporting.domain.definition;

public record ReportSheetFreeze(int startRow, int startColumn, int ySplit, int xSplit) {
    public ReportSheetFreeze {
        if (startRow < 0 || startColumn < 0 || ySplit < 0 || xSplit < 0) {
            throw new IllegalArgumentException("sheet freeze values must be non-negative");
        }
    }
}
