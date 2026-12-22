package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import java.time.Instant;
import java.util.Objects;

public record MessagingConfigurationAction(Long id, MetadataOwner owner, MessagingResourceKind resourceKind,
        Long resourceId, MessagingConfigurationActionType action, Long beforeRevisionId, Long afterRevisionId,
        Long actorId, Long operationAppId, Long operationTenantId, Instant occurredAt) {
    public MessagingConfigurationAction {
        id = MessagingConfigValues.id(id);
        owner = MessagingConfigValues.owner(owner);
        Objects.requireNonNull(resourceKind, "resourceKind is required");
        resourceId = MessagingConfigValues.id(resourceId);
        Objects.requireNonNull(action, "action is required");
        actorId = MessagingConfigValues.id(actorId);
        operationAppId = MessagingConfigValues.id(operationAppId);
        operationTenantId = MessagingConfigValues.id(operationTenantId);
        Objects.requireNonNull(occurredAt, "occurredAt is required");
    }
}
