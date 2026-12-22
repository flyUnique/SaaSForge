package io.saasforge.messaging.core;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import java.util.Objects;

/** Actual SDK handle identity. Adapters supply this independently of every message header. */
public record MessageReceiveContext(Long connectionId,Long connectionRevisionId,Long subscriptionId,Long subscriptionRevisionId,
        MetadataOwner subscriptionOwner,String consumerCode,MessageChannel channel) {
    public MessageReceiveContext {
        connectionId=MessagingConfigValues.id(connectionId);connectionRevisionId=MessagingConfigValues.id(connectionRevisionId);
        subscriptionId=MessagingConfigValues.id(subscriptionId);subscriptionRevisionId=MessagingConfigValues.id(subscriptionRevisionId);
        subscriptionOwner=MessagingConfigValues.owner(subscriptionOwner);consumerCode=MessagingConfigValues.code(consumerCode);
        Objects.requireNonNull(channel,"observed channel required");
    }
}
