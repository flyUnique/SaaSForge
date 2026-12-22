package io.saasforge.retention.application;

import java.util.List;
import java.util.Objects;

public record RetentionHoldPage(
        List<RetentionHold> items,
        long total,
        int pageNo,
        int pageSize
) {
    public RetentionHoldPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
        if (pageNo < 1 || pageSize < 1) {
            throw new IllegalArgumentException("pageNo and pageSize must be positive");
        }
    }
}
