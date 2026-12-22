package io.saasforge.notification.application;

import java.util.List;

public record SelectedDeliveryDispatchResult(List<Item> items) {
    public SelectedDeliveryDispatchResult {
        items = List.copyOf(items);
    }

    public record Item(Long deliveryId, Status status) {
    }

    public enum Status {
        DISPATCHED, FAILED, SKIPPED, UNKNOWN
    }
}
