package io.saasforge.messaging.core;

import java.time.Duration;

public interface MessageMetrics {

    void recordOutboxPublished(String channelCode, MessageBrokerType broker, String outcome);

    void recordConsumer(String channelCode, MessageBrokerType broker, String outcome, Duration duration);

    static MessageMetrics noop() {
        return new MessageMetrics() {
            @Override
            public void recordOutboxPublished(String channelCode, MessageBrokerType broker, String outcome) {
            }

            @Override
            public void recordConsumer(
                    String channelCode,
                    MessageBrokerType broker,
                    String outcome,
                    Duration duration
            ) {
            }
        };
    }
}
