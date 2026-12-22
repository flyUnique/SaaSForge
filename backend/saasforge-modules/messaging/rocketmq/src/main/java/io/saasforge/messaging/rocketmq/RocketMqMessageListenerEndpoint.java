package io.saasforge.messaging.rocketmq;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.port.MessageReceiver;
import org.apache.rocketmq.common.message.MessageConst;
import org.apache.rocketmq.common.message.MessageExt;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;

final class RocketMqMessageListenerEndpoint {
    private final ResolvedSubscription subscription;
    private final MessageReceiver receiver;
    RocketMqMessageListenerEndpoint(ResolvedSubscription subscription, MessageReceiver receiver) { this.subscription = subscription; this.receiver = receiver; }
    void receive(MessageExt message) {
        var destination = subscription.target().channel().destination();
        if (!destination.require("topic").equals(message.getTopic())) throw new IllegalArgumentException("unexpected RocketMQ Topic");
        var headers = new LinkedHashMap<String, String>();
        message.getProperties().forEach((key, value) -> { if (!MessageConst.STRING_HASH_SET.contains(key)) headers.put(key, value); });
        receiver.receive(MessageTransportHeaders.envelope(MessageBrokerType.ROCKETMQ, headers, new String(message.getBody(), StandardCharsets.UTF_8)), subscription.receiveContext());
    }
}
