package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagePublishMode;
import java.time.Instant;
import java.util.Objects;

public record MessagingBindingRevision(Long id, MetadataOwner owner, Long bindingId, long revisionNo,
        ConnectionRevisionReference connection, Long connectionId, MessageBrokerType brokerType,
        BrokerDestinationSettings destination, MessagePublishMode publishMode, Long changedBy, Instant createdAt) {
    public MessagingBindingRevision {
        id = MessagingConfigValues.id(id);
        owner = MessagingConfigValues.owner(owner);
        bindingId = MessagingConfigValues.id(bindingId);
        if (revisionNo < 1) throw new IllegalArgumentException("positive revision number is required");
        Objects.requireNonNull(connection, "connection is required");
        connectionId = MessagingConfigValues.id(connectionId);
        Objects.requireNonNull(brokerType, "brokerType is required");
        Objects.requireNonNull(destination, "destination is required").validateFor(brokerType);
        Objects.requireNonNull(publishMode, "publishMode is required");
        changedBy = MessagingConfigValues.id(changedBy);
        Objects.requireNonNull(createdAt, "createdAt is required");
    }
}
