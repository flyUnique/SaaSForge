package io.saasforge.notification.application;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageType;

import java.util.Objects;

/**
 * Admin send-record row: delivery facts plus request-level message type.
 */
public record MessageDeliveryListItem(
        @JsonUnwrapped MessageDelivery delivery,
        MessageType messageType,
        Long asyncJobId
) {

    public MessageDeliveryListItem(MessageDelivery delivery,MessageType messageType) { this(delivery,messageType,null); }

    public MessageDeliveryListItem {
        Objects.requireNonNull(delivery, "delivery must not be null");
        Objects.requireNonNull(messageType, "messageType must not be null");
    }

    public static MessageDeliveryListItem of(MessageDelivery delivery, MessageType messageType) {
        return new MessageDeliveryListItem(delivery, messageType);
    }
}
