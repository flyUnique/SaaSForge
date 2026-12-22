package io.saasforge.im.core;

import java.time.Instant;

public record ImConversation(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long channelId,
        String externalKey,
        ImMode mode,
        Long handlerId,
        long sequenceNo,
        Long activeDispatchId,
        Long createdBy,
        String updatedByType,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        long version) {
}
