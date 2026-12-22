package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;

public record PlannedRecipientDelivery(
        MessageChannel channel,
        ResolvedMessageRecipient recipient
) {
}
