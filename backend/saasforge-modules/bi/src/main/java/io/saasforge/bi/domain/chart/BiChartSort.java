package io.saasforge.bi.domain.chart;

import java.util.Objects;

public record BiChartSort(
        BiChartSortTarget target,
        int bindingOrder,
        BiSortDirection direction,
        BiNullOrder nullOrder
) {

    public BiChartSort {
        Objects.requireNonNull(target, "target");
        if (bindingOrder < 0) {
            throw new IllegalArgumentException("bindingOrder must be non-negative");
        }
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(nullOrder, "nullOrder");
    }
}
