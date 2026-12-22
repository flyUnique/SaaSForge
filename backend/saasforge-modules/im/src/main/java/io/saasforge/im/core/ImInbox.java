package io.saasforge.im.core;

import java.time.Instant;

public record ImInbox(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long channelId,
        String externalMessageKey,
        String fingerprint,
        Long messageId,
        Long dispatchId,
        Long receivedBy,
        Instant receivedAt) {
}
