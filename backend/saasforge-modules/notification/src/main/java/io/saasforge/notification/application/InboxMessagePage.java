package io.saasforge.notification.application;

import io.saasforge.notification.domain.InboxMessage;

import java.util.List;
import java.util.Objects;

public record InboxMessagePage(List<InboxMessage> items, long total) {
    public InboxMessagePage {
        Objects.requireNonNull(items, "items must not be null");
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
        items = List.copyOf(items);
    }
}
