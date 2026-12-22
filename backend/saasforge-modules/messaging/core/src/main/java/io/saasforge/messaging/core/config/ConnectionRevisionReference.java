package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;

public record ConnectionRevisionReference(MetadataOwner owner, Long revisionId) {
    public ConnectionRevisionReference {
        owner = MessagingConfigValues.owner(owner);
        revisionId = MessagingConfigValues.id(revisionId);
    }
}
