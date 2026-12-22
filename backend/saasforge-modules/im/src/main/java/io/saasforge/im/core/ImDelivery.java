package io.saasforge.im.core;

import java.time.Instant;

public record ImDelivery(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        Long messageId,
        Long dispatchId,
        Long channelId,
        String deliveryKey,
        ImDeliveryState state,
        int attempts,
        String claimToken,
        Instant claimUntil,
        Instant nextAttemptAt,
        Long releasedBy,
        Instant releasedAt,
        String receipt,
        String failureCode,
        long version,
        Instant createdAt,
        boolean unresolvedAcceptance,
        Instant terminalAt) {
}
