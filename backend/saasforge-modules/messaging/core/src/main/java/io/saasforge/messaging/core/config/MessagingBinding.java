package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import java.time.Instant;
import java.util.Objects;

public record MessagingBinding(Long id, MetadataOwner owner, String code, String name, String channelCode,
        boolean defaultTarget, MessagingConfigurationStatus status, Long activeRevisionId, long latestRevisionNo,
        long versionNo, Long createdBy, Instant createdAt, Long updatedBy, Instant updatedAt) {
    public MessagingBinding {
        id = MessagingConfigValues.id(id);
        owner = MessagingConfigValues.owner(owner);
        code = MessagingConfigValues.code(code);
        name = MessagingConfigValues.text(name, 160, "name");
        channelCode = MessagingConfigValues.code(channelCode);
        Objects.requireNonNull(status, "status is required");
        if (activeRevisionId != null) MessagingConfigValues.id(activeRevisionId);
        if (latestRevisionNo < 1 || versionNo < 0 || (status == MessagingConfigurationStatus.ACTIVE && activeRevisionId == null)
                || (defaultTarget && (status == MessagingConfigurationStatus.ARCHIVED || activeRevisionId == null))) throw new IllegalArgumentException("invalid binding revision state");
        createdBy = MessagingConfigValues.id(createdBy);
        updatedBy = MessagingConfigValues.id(updatedBy);
        Objects.requireNonNull(createdAt, "createdAt is required");
        Objects.requireNonNull(updatedAt, "updatedAt is required");
    }
}
