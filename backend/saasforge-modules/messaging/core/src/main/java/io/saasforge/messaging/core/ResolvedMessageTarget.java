package io.saasforge.messaging.core;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import java.util.Objects;

/** Immutable non-secret execution body; current eligibility is rechecked on every restore. */
public record ResolvedMessageTarget(MessageTargetReference reference, MessageChannel channel,
        MetadataOwner connectionOwner, BrokerConnectionSettings settings) {
    public ResolvedMessageTarget {
        Objects.requireNonNull(reference,"target reference required");
        Objects.requireNonNull(channel,"channel required");
        connectionOwner=MessagingConfigValues.owner(connectionOwner);
        if (Objects.requireNonNull(settings,"connection settings required").brokerType()!=channel.brokerType()) {
            throw new IllegalArgumentException("target and connection Broker types differ");
        }
    }
}
