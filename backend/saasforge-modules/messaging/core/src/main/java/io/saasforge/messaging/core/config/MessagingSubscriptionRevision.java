package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import java.time.Instant;
import java.util.Objects;

public record MessagingSubscriptionRevision(Long id, MetadataOwner owner, Long subscriptionId, long revisionNo,
        BindingRevisionReference binding, Long connectionId, String workerGroup, SubscriptionSettings settings,
        String physicalGroup, String physicalQueue, Long changedBy, Instant createdAt) {
    public MessagingSubscriptionRevision {
        id = MessagingConfigValues.id(id);
        owner = MessagingConfigValues.owner(owner);
        subscriptionId = MessagingConfigValues.id(subscriptionId);
        if (revisionNo < 1) throw new IllegalArgumentException("positive revision number is required");
        Objects.requireNonNull(binding, "binding is required");
        connectionId = MessagingConfigValues.id(connectionId);
        workerGroup = MessagingConfigValues.code(workerGroup);
        Objects.requireNonNull(settings, "settings are required");
        if (!Objects.equals(physicalGroup, MessagingGroupNames.qualify(owner, subscriptionId, settings.groupName()))
                || !Objects.equals(physicalQueue, MessagingGroupNames.qualify(owner, subscriptionId, settings.queueName()))) {
            throw new IllegalArgumentException("physical Group and Queue must have the declared owner identity");
        }
        changedBy = MessagingConfigValues.id(changedBy);
        Objects.requireNonNull(createdAt, "createdAt is required");
    }
}
