package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public record BatchDispatchMessageDeliveriesCommand(
        SecurityContext context,
        MessageDeliveryStatus status,
        MessageChannel channel,
        String templateCode,
        Instant createdFrom,
        Instant createdTo,
        int limit
) {
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 100;

    public BatchDispatchMessageDeliveriesCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (limit <= 0) {
            limit = DEFAULT_LIMIT;
        }
        if (limit > MAX_LIMIT) {
            limit = MAX_LIMIT;
        }
        templateCode = normalize(templateCode);
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
