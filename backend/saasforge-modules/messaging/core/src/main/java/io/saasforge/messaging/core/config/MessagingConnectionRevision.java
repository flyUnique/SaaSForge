package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.crypto.EncryptedCredential;
import java.time.Instant;
import java.util.Objects;

public record MessagingConnectionRevision(Long id, MetadataOwner owner, Long connectionId, long revisionNo,
        BrokerConnectionSettings settings, EncryptedCredential credential, Long changedBy, Instant createdAt) {
    public MessagingConnectionRevision {
        id = MessagingConfigValues.id(id);
        owner = MessagingConfigValues.owner(owner);
        connectionId = MessagingConfigValues.id(connectionId);
        if (revisionNo < 1) throw new IllegalArgumentException("positive revision number is required");
        Objects.requireNonNull(settings, "settings are required");
        if (settings.credentialKind() == MessagingCredentialKind.NONE && credential != null) {
            throw new IllegalArgumentException("credential must match connection authentication");
        }
        changedBy = MessagingConfigValues.id(changedBy);
        Objects.requireNonNull(createdAt, "createdAt is required");
    }
    @Override public String toString() {
        return "MessagingConnectionRevision[id=" + id + ",connectionId=" + connectionId + ",revisionNo=" + revisionNo + ",credential=redacted]";
    }
}
