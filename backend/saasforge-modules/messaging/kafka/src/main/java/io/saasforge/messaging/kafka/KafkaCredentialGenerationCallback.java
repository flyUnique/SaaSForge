package io.saasforge.messaging.kafka;

import org.apache.kafka.common.security.authenticator.SaslClientCallbackHandler;

import javax.security.auth.callback.Callback;
import javax.security.auth.callback.UnsupportedCallbackException;
import javax.security.auth.login.AppConfigurationEntry;
import java.util.List;
import java.util.Map;

/** Kafka constructs a handler for each client and calls it on every PLAIN or SCRAM exchange. */
public final class KafkaCredentialGenerationCallback extends SaslClientCallbackHandler {
    static final String GENERATION_CHECK = "saasforge.messaging.generation.check";
    private Runnable checkGeneration;

    @Override
    public void configure(Map<String, ?> settings, String mechanism, List<AppConfigurationEntry> entries) {
        super.configure(settings, mechanism, entries);
        if (!(settings.get(GENERATION_CHECK) instanceof Runnable check)) {
            throw new IllegalStateException("MESSAGING_KAFKA_GENERATION_CHECK_REQUIRED");
        }
        checkGeneration = check;
    }

    @Override
    public void handle(Callback[] callbacks) throws UnsupportedCallbackException {
        try {
            checkGeneration.run();
        } catch (RuntimeException rejected) {
            throw new IllegalStateException("MESSAGING_KAFKA_GENERATION_UNAVAILABLE");
        }
        super.handle(callbacks);
    }
}
