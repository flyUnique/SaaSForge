package io.saasforge.bi.domain.dashboard;

public record DashboardLayout(int columns, int rowHeight, int gap) {

    public static final int APPROVED_COLUMNS = 12;

    public DashboardLayout {
        if (columns != APPROVED_COLUMNS) {
            throw new IllegalArgumentException("dashboard layout must have 12 columns");
        }
        if (rowHeight <= 0) {
            throw new IllegalArgumentException("rowHeight must be positive");
        }
        if (gap < 0) {
            throw new IllegalArgumentException("gap must not be negative");
        }
    }

    public static DashboardLayout standard() {
        return new DashboardLayout(APPROVED_COLUMNS, 32, 16);
    }
}
