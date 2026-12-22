package io.saasforge.reporting.domain.definition;
public record ReportRepeatBand(int startRowIndex, int endRowIndex) {
    public ReportRepeatBand { if (startRowIndex < 0 || endRowIndex < startRowIndex) throw new IllegalArgumentException("repeat band rows are invalid"); }
}
