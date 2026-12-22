package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.ResolvedMessageTarget;

@FunctionalInterface
public interface MessageTargetSender {
    void send(ResolvedMessageTarget target, MessageEnvelope envelope);
}
