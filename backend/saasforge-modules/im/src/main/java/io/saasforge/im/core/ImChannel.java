package io.saasforge.im.core;

import java.time.Instant;

public record ImChannel(
        Long id,
        Long tenantId,
        Long sourceAppId,
        String publicKey,
        ImChannelType type,
        ImChannelStatus status,
        Long definitionId,
        String alias,
        String destination,
        boolean receiverDedupe,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        long version) {
}
