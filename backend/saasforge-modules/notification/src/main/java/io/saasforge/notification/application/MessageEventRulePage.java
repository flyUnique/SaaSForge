package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageEventRule;

import java.util.List;
import java.util.Objects;

public record MessageEventRulePage(
        List<MessageEventRule> items,
        long total
) {

    public MessageEventRulePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
