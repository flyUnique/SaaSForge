package io.saasforge.messaging.port;
import java.time.Duration;
public interface BrokerConsumerHandle extends AutoCloseable {
    void startPolling();
    boolean isReady();
    void stopPolling();
    boolean awaitQuiescence(Duration timeout);
    @Override void close();
}
