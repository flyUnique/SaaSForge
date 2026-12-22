package io.saasforge.sharelink.application;

import io.saasforge.sharelink.domain.ResourceShareExtensionPayloads;
import io.saasforge.sharelink.domain.ResourceShareLinkStatus;

import java.time.Instant;
import java.util.Map;

public record ResourceShareLinkView(
        Long shareLinkId,
        Long appId,
        Long tenantId,
        String scenario,
        String resourceType,
        String resourceCode,
        Long resourceVersionId,
        Integer resourceRevision,
        ResourceShareLinkStatus status,
        Instant expiresAt,
        Long createdBy,
        Long revokedBy,
        Instant createdAt,
        Instant updatedAt,
        Instant revokedAt,
        Long versionNo,
        Map<String, Object> extensionPayload
) {

    public ResourceShareLinkView {
        extensionPayload = ResourceShareExtensionPayloads.normalize(extensionPayload);
    }
}
