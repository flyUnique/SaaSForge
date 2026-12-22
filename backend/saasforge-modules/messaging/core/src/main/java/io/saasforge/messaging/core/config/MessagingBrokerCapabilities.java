package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record MessagingBrokerCapabilities(MessageBrokerType brokerType,Set<MessagingCredentialKind> credentialKinds,
        List<String> authenticationModes,boolean tlsSupported,String tlsPolicy) {
    public MessagingBrokerCapabilities {
        Objects.requireNonNull(brokerType);credentialKinds=Set.copyOf(credentialKinds);authenticationModes=List.copyOf(authenticationModes);
        if (credentialKinds.isEmpty() || authenticationModes.isEmpty() || tlsPolicy==null || !tlsPolicy.matches("[A-Z][A-Z0-9_]+")) throw new IllegalArgumentException("explicit Broker capabilities required");
    }
}
