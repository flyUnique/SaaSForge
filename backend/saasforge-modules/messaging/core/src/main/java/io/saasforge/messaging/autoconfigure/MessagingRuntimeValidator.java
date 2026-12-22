package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.port.BrokerMessageSender;
import org.springframework.beans.factory.InitializingBean;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

public final class MessagingRuntimeValidator implements InitializingBean {

    private final Map<String, MessageChannel> channels;
    private final Map<MessageBrokerType, BrokerMessageSender> senders;
    private final boolean outboxSchedulerEnabled;
    private final BooleanSupplier publisherAvailable;

    public MessagingRuntimeValidator(
            Map<String, MessageChannel> channels,
            List<BrokerMessageSender> senders,
            boolean outboxSchedulerEnabled,
            BooleanSupplier publisherAvailable
    ) {
        this.channels = Map.copyOf(Objects.requireNonNull(channels, "channels must not be null"));
        this.senders = senderMap(senders);
        this.outboxSchedulerEnabled = outboxSchedulerEnabled;
        this.publisherAvailable = Objects.requireNonNull(publisherAvailable, "publisherAvailable must not be null");
    }

    @Override
    public void afterPropertiesSet() {
        if (!publisherAvailable.getAsBoolean()) {
            return;
        }
        channels.values().forEach(this::validateChannel);
    }

    private void validateChannel(MessageChannel channel) {
        if (!senders.containsKey(channel.brokerType())) {
            throw new MessageException(
                    "message sender is not configured for broker "
                            + channel.brokerType()
                            + " on channel "
                            + channel.channelCode()
            );
        }
        if (channel.publishMode() == MessagePublishMode.RELIABLE_OUTBOX && !outboxSchedulerEnabled) {
            throw new MessageException(
                    "reliable outbox channel "
                            + channel.channelCode()
                            + " requires saasforge.messaging.outbox.enabled=true"
            );
        }
    }

    private static Map<MessageBrokerType, BrokerMessageSender> senderMap(List<BrokerMessageSender> senders) {
        Map<MessageBrokerType, BrokerMessageSender> senderMap = new LinkedHashMap<>();
        for (BrokerMessageSender sender : Objects.requireNonNull(senders, "senders must not be null")) {
            BrokerMessageSender effectiveSender = Objects.requireNonNull(sender, "sender must not be null");
            if (senderMap.putIfAbsent(effectiveSender.brokerType(), effectiveSender) != null) {
                throw new IllegalArgumentException("multiple message senders configured for broker " + effectiveSender.brokerType());
            }
        }
        return Map.copyOf(senderMap);
    }
}
