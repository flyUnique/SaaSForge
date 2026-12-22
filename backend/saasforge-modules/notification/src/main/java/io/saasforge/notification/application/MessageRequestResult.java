package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageRequest;

import java.util.List;

public record MessageRequestResult(
        MessageRequest request,
        List<MessageDelivery> deliveries
) {
}
