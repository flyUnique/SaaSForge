package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.util.LinkedHashMap;
import java.util.Map;

public record TopicDestination(String topic, String tag, Integer delayLevel) implements BrokerDestinationSettings {
    public TopicDestination {
        topic = MessagingConfigValues.text(topic, 249, "topic");
        if (tag != null) tag = MessagingConfigValues.text(tag, 128, "tag");
        if (delayLevel != null && (delayLevel < 0 || delayLevel > 18)) throw new IllegalArgumentException("invalid RocketMQ delay level");
    }
    @Override public void validateFor(MessageBrokerType broker) {
        if (broker == MessageBrokerType.RABBITMQ || (broker == MessageBrokerType.KAFKA && (tag != null || delayLevel != null))
                || (broker == MessageBrokerType.ROCKETMQ && tag == null)) {
            throw new IllegalArgumentException("destination does not match broker type");
        }
    }
    @Override public Map<String, String> transportValues() {
        var values = new LinkedHashMap<String, String>();
        values.put("topic", topic);
        if (tag != null) values.put("tag", tag);
        if (delayLevel != null) values.put("delay-level", delayLevel.toString());
        return Map.copyOf(values);
    }
}
