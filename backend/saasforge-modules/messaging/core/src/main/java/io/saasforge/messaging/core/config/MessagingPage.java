package io.saasforge.messaging.core.config;

import java.util.List;

public record MessagingPage<T>(List<T> items, long total, int pageNo, int pageSize) {
    public MessagingPage {
        items = List.copyOf(items);
        if (total < 0 || pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("invalid page");
    }
}
