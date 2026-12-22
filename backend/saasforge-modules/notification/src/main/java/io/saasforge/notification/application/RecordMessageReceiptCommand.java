package io.saasforge.notification.application;

import io.saasforge.security.SecurityContext;

public record RecordMessageReceiptCommand(
        SecurityContext context,
        String providerCode,
        String providerMessageId,
        String providerStatus,
        boolean delivered,
        String errorCode,
        String errorMessage
) {
}
