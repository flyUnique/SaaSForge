package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;

public record BindingRevisionReference(MetadataOwner owner, Long revisionId) {
    public BindingRevisionReference {
        owner = MessagingConfigValues.owner(owner);
        revisionId = MessagingConfigValues.id(revisionId);
    }
}
