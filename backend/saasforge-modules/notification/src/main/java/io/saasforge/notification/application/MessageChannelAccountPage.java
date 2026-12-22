package io.saasforge.notification.application;

import java.util.List;
import java.util.Objects;

public record MessageChannelAccountPage(
        List<MessageChannelAccountView> items,
        long total
) {

    public MessageChannelAccountPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
