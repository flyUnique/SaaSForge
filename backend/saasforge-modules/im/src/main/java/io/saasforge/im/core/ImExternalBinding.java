package io.saasforge.im.core;

import java.time.Instant;

public record ImExternalBinding(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long channelId,
        String externalSubject,
        Long principalId,
        ImBindingStatus status,
        String identityReference,
        Long sessionId,
        Long boundBy,
        Instant boundAt,
        Long activatedBy,
        Instant activatedAt,
        Long revokedBy,
        Instant revokedAt) {
}
