package io.saasforge.notification.application;

import io.saasforge.security.SecurityContext;

public record ChangeMessageChannelAccountStatusCommand(
        SecurityContext context,
        Long accountId
) {
}
