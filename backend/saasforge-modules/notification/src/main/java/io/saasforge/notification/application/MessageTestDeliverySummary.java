package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;

import java.util.Objects;

public record MessageTestDeliverySummary(
        Long id,
        MessageChannel channel,
        MessageDeliveryStatus status,
        String target,
        String providerCode,
        String providerStatus,
        String providerErrorCode,
        Long asyncJobId
) {

    public MessageTestDeliverySummary(Long id,MessageChannel channel,MessageDeliveryStatus status,String target,
            String providerCode,String providerStatus,String providerErrorCode) {
        this(id,channel,status,target,providerCode,providerStatus,providerErrorCode,null);
    }
    public MessageTestDeliverySummary withJob(Long jobId) {
        return new MessageTestDeliverySummary(id,channel,status,target,providerCode,providerStatus,providerErrorCode,jobId);
    }

    public MessageTestDeliverySummary {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(target, "target must not be null");
    }

    public static MessageTestDeliverySummary from(MessageDelivery delivery, String target) {
        Objects.requireNonNull(delivery, "delivery must not be null");
        return new MessageTestDeliverySummary(
                delivery.id(),
                delivery.channel(),
                delivery.status(),
                target,
                delivery.providerCode(),
                delivery.providerStatus(),
                delivery.providerErrorCode()
        );
    }
}
