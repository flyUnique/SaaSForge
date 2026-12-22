package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record ListMessageDeliveriesQuery(
        SecurityContext context,
        String keyword,
        MessageChannel channel,
        MessageType messageType,
        MessageDeliveryStatus status,
        Long requestId,
        int pageNo,
        int pageSize
) {

    private static final int MAX_PAGE_SIZE = 100;

    public ListMessageDeliveriesQuery {
        Objects.requireNonNull(context, "context must not be null");
        keyword = normalizeKeyword(keyword);
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("pageSize must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    private static String normalizeKeyword(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
