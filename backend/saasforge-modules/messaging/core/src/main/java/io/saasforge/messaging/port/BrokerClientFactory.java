package io.saasforge.messaging.port;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import java.util.function.Consumer;
public interface BrokerClientFactory {
    MessageBrokerType brokerType();
    /** An undeclared extension is shown as unknown, never inferred as supporting authentication or TLS. */
    default java.util.Optional<io.saasforge.messaging.core.config.MessagingBrokerCapabilities> capabilities() { return java.util.Optional.empty(); }
    /** Prepare a handle before network work. The owner runs the bounded, read-only handshake or metadata request. */
    default BrokerProbeHandle openProbe(ConnectionAccess access) { throw new UnsupportedOperationException("Broker read-only probe is unavailable"); }
    BrokerProducerHandle openProducer(ConnectionAccess access);
    /** Transfer one exact handle synchronously. Adapters that allocate before startup can transfer it before starting the SDK. */
    default void openProducer(ConnectionAccess access, Consumer<BrokerProducerHandle> own) {
        own.accept(openProducer(access));
    }
    BrokerConsumerHandle openConsumer(ConnectionAccess access,ResolvedSubscription subscription,MessageReceiver receiver);
    default void validate(BrokerConnectionSettings settings) {
        if (settings.brokerType()!=brokerType()) throw new IllegalArgumentException("unsupported Broker settings");
    }
}
