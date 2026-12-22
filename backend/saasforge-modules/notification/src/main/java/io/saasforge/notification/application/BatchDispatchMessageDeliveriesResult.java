package io.saasforge.notification.application;

import java.util.List;

public record BatchDispatchMessageDeliveriesResult(
        int requestedCount,
        int dispatchedCount,
        int skippedCount,
        List<Item> items
) {
    public BatchDispatchMessageDeliveriesResult {
        if (requestedCount < 0 || dispatchedCount < 0 || skippedCount < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
        items = items == null ? List.of() : List.copyOf(items);
    }

    public record Item(
            Long deliveryId,
            String status,
            String message
    ) {
    }
}
