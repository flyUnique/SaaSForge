package io.saasforge.messaging.port;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageChannel;
public interface BrokerProducerHandle extends AutoCloseable {
    void send(MessageEnvelope envelope,MessageChannel channel);
    @Override void close();
}
