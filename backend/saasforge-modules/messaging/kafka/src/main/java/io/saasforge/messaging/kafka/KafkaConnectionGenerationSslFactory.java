package io.saasforge.messaging.kafka;

import org.apache.kafka.common.security.ssl.DefaultSslEngineFactory;

import javax.net.ssl.SSLEngine;
import java.util.Map;

/** Retains Kafka's default trust and hostname checking while fencing every new TLS connection. */
public final class KafkaConnectionGenerationSslFactory extends DefaultSslEngineFactory {
    private Runnable checkGeneration;

    @Override
    public void configure(Map<String, ?> settings) {
        if (!(settings.get(KafkaCredentialGenerationCallback.GENERATION_CHECK) instanceof Runnable check)) {
            throw new IllegalStateException("MESSAGING_KAFKA_GENERATION_CHECK_REQUIRED");
        }
        checkGeneration = check;
        super.configure(settings);
    }

    @Override
    public SSLEngine createClientSslEngine(String peerHost, int peerPort, String endpointIdentification) {
        try {
            checkGeneration.run();
        } catch (RuntimeException rejected) {
            throw new IllegalStateException("MESSAGING_KAFKA_GENERATION_UNAVAILABLE");
        }
        return super.createClientSslEngine(peerHost, peerPort, endpointIdentification);
    }
}
