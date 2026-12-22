package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.security.SecurityContext;

/** Protocol-specific credential bindings are supplied by the host application. */
public interface MessagingManagedCredentialPort {
    boolean manages(BrokerConnectionSettings settings);
    void bind(SecurityContext context, MessagingConnectionRevision revision, CredentialUpdate update, MessagingConnectionRevision previous);
    void requireActivatable(SecurityContext context, MessagingConnectionRevision revision);
    boolean configured(MessagingConnectionRevision revision);
    ConnectionAccess access(MessagingConnectionRevision revision, Execution execution);

    sealed interface Execution permits Probe, Send, Subscribe, Frame { }
    record Probe(SecurityContext context) implements Execution { }
    record Send(MessageEnvelope envelope) implements Execution { }
    record Subscribe(MessagingNodeIdentity node, ResolvedSubscription subscription) implements Execution { }
    record Frame(MessagingNodeIdentity node, ResolvedSubscription subscription, MessageEnvelope envelope) implements Execution { }
}
