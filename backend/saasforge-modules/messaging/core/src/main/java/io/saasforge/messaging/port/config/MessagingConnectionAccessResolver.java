package io.saasforge.messaging.port.config;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.ResolvedMessageTarget;
@FunctionalInterface
public interface MessagingConnectionAccessResolver { ConnectionAccess resolve(ResolvedMessageTarget target,MessageEnvelope envelope);
    default void admitFrame(io.saasforge.messaging.core.MessagingNodeIdentity node,
            io.saasforge.messaging.core.ResolvedSubscription subscription, ConnectionAccess receiving, MessageEnvelope envelope) {
        receiving.admit();
    }

    default ConnectionAccess resolveSubscription(io.saasforge.messaging.core.MessagingNodeIdentity node,io.saasforge.messaging.core.ResolvedSubscription subscription) {
        throw new UnsupportedOperationException("subscription access resolver required");
    }
}
