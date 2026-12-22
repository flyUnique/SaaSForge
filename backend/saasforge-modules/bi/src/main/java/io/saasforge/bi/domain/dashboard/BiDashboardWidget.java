package io.saasforge.bi.domain.dashboard;

import io.saasforge.bi.domain.version.BiContractSupport;

public record BiDashboardWidget(
        String widgetKey,
        Long chartVersionId,
        int x,
        int y,
        int w,
        int h,
        int minW,
        int minH,
        String titleOverride,
        boolean visible,
        Integer refreshSeconds
) {

    public BiDashboardWidget {
        BiContractSupport.requireText(widgetKey, "widgetKey");
        if (widgetKey.length() > 64) {
            throw new IllegalArgumentException("widgetKey must not exceed 64 characters");
        }
        BiContractSupport.requirePositive(chartVersionId, "chartVersionId");
        if (titleOverride != null) {
            BiContractSupport.requireText(titleOverride, "titleOverride");
            if (titleOverride.length() > 120) {
                throw new IllegalArgumentException(
                        "titleOverride must not exceed 120 characters");
            }
        }
        if (y < 0) {
            throw new IllegalArgumentException("widget y coordinate must not be negative");
        }
        if (w <= 0 || h <= 0 || minW <= 0 || minH <= 0) {
            throw new IllegalArgumentException("widget sizes must be positive");
        }
        long right = (long) x + (long) w;
        if (x < 0 || x >= DashboardLayout.APPROVED_COLUMNS
                || right > DashboardLayout.APPROVED_COLUMNS) {
            throw new IllegalArgumentException("widget must fit within 12 columns");
        }
        if (minW > w || minH > h) {
            throw new IllegalArgumentException("widget minimum size must fit its current size");
        }
        if (refreshSeconds != null && refreshSeconds <= 0) {
            throw new IllegalArgumentException("refreshSeconds must be positive");
        }
    }
}
