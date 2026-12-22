package io.saasforge.reporting.domain.definition;

public record ReportRepeatRegionLayout(int startColumnIndex, int endColumnIndex) {

    public ReportRepeatRegionLayout {
        if (startColumnIndex < 0) {
            throw new IllegalArgumentException("startColumnIndex must be non-negative");
        }
        if (endColumnIndex < startColumnIndex) {
            throw new IllegalArgumentException("endColumnIndex must be greater than or equal to startColumnIndex");
        }
    }
}
