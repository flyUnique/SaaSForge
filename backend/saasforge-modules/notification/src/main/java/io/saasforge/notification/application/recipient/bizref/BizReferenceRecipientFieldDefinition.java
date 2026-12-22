package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;

import java.util.List;

public record BizReferenceRecipientFieldDefinition(
        String fieldKey,
        String displayName,
        RecipientType recipientType,
        List<MessageChannel> supportedChannels,
        boolean required,
        String description
) {

    public BizReferenceRecipientFieldDefinition {
        if (fieldKey == null || fieldKey.isBlank()) {
            throw new IllegalArgumentException("fieldKey must not be blank");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        if (recipientType == null) {
            throw new IllegalArgumentException("recipientType must not be null");
        }
        supportedChannels = supportedChannels == null ? List.of() : List.copyOf(supportedChannels);
        if (supportedChannels.isEmpty()) {
            throw new IllegalArgumentException("supportedChannels must not be empty");
        }
    }
}
