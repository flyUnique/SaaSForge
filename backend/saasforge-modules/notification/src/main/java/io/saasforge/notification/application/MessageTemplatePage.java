package io.saasforge.notification.application;

import java.util.List;
import java.util.Objects;

public record MessageTemplatePage(
        List<MessageTemplateListItem> items,
        long total
) {

    public MessageTemplatePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
