package io.saasforge.app.messaging;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.port.MessageTargetSender;
import org.springframework.context.ApplicationContext;

/** Controlled duplicate emission uses the same exact persisted target as normal dispatch. */
final class BrokerAcceptanceReplay {
    private BrokerAcceptanceReplay() { }
    static void send(ApplicationContext context,MessageEnvelope envelope) {
        var target=context.getBean(MessagingTargetResolver.class).restore(envelope.executionScope(),envelope.tenantId(),envelope.sourceAppId(),envelope.target());
        context.getBean(MessageTargetSender.class).send(target,envelope);
    }
}
