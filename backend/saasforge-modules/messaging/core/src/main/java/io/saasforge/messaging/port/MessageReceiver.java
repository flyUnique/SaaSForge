package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageReceiveContext;

@FunctionalInterface
public interface MessageReceiver {
    void receive(MessageEnvelope envelope, MessageReceiveContext source);

    /** The dispatcher can acknowledge an already-settled frame without a new material admission. */
    default void receive(MessageEnvelope envelope, MessageReceiveContext source, Runnable admit, Runnable verifyReplay) {
        admit.run();
        receive(envelope, source);
    }
}
