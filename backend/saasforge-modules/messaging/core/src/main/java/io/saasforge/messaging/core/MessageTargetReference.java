package io.saasforge.messaging.core;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingConfigValues;

/** Accepted target identity; no address or credential can be supplied through this reference. */
public record MessageTargetReference(MetadataOwner bindingOwner, Long bindingRevisionId, Long connectionId, Long connectionRevisionId) {
    public MessageTargetReference {
        bindingOwner=MessagingConfigValues.owner(bindingOwner);
        bindingRevisionId=MessagingConfigValues.id(bindingRevisionId);
        connectionId=MessagingConfigValues.id(connectionId);
        connectionRevisionId=MessagingConfigValues.id(connectionRevisionId);
    }
}
