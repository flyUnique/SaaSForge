package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;

import java.util.List;
import java.util.Objects;

public record ResolvedMessageRecipient(
        RecipientType recipientType,
        String recipientId,
        String addressHash,
        String addressMask,
        List<MessageChannel> channels,
        String sourceStrategyType,
        boolean directAddressAllowed
) {

    public ResolvedMessageRecipient {
        Objects.requireNonNull(recipientType, "recipientType must not be null");
        channels = channels == null || channels.isEmpty() ? defaultChannels(recipientType) : List.copyOf(channels);
    }

    public ResolvedMessageRecipient(
            RecipientType recipientType,
            String recipientId,
            String addressHash,
            String addressMask,
            List<MessageChannel> channels,
            String sourceStrategyType
    ) {
        this(recipientType, recipientId, addressHash, addressMask, channels, sourceStrategyType, false);
    }

    public String recipientKey() {
        if (recipientId != null && !recipientId.isBlank()) {
            return recipientId;
        }
        if (addressHash != null && !addressHash.isBlank()) {
            return addressHash;
        }
        return "";
    }

    private static List<MessageChannel> defaultChannels(RecipientType recipientType) {
        return switch (recipientType) {
            case SYS_USER, CUSTOMER, EXTERNAL_SUBJECT -> List.of(MessageChannel.INBOX);
            case EMAIL_ADDRESS -> List.of(MessageChannel.EMAIL);
            case PHONE_NUMBER -> List.of(MessageChannel.SMS);
            case DINGTALK_GROUP -> List.of(MessageChannel.DINGTALK);
            case HTTP_CALLBACK_TARGET -> List.of(MessageChannel.HTTP_CALLBACK);
        };
    }
}
