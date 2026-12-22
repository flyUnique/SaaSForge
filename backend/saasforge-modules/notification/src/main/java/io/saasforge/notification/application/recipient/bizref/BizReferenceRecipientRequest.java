package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.notification.domain.MessageChannel;

import java.util.List;

public record BizReferenceRecipientRequest(
        String fieldKey,
        List<MessageChannel> channels,
        boolean required
) {

    public BizReferenceRecipientRequest {
        if (fieldKey == null || fieldKey.isBlank()) {
            throw new IllegalArgumentException("fieldKey must not be blank");
        }
        channels = channels == null ? List.of() : List.copyOf(channels);
    }
}
