package io.saasforge.sharelink.application;

import io.saasforge.sharelink.domain.ResourceShareExtensionPayloads;

import java.time.Instant;
import java.util.Map;

public record CreatedResourceShareLink(
        Long shareLinkId,
        String shareToken,
        String scenario,
        String resourceType,
        String resourceCode,
        Long resourceVersionId,
        Integer resourceRevision,
        Instant expiresAt,
        Long versionNo,
        Map<String, Object> extensionPayload
) {

    public CreatedResourceShareLink {
        extensionPayload = ResourceShareExtensionPayloads.normalize(extensionPayload);
    }

    public CreatedResourceShareLink(
            Long shareLinkId,
            String shareToken,
            String scenario,
            String resourceType,
            String resourceCode,
            Long resourceVersionId,
            Integer resourceRevision,
            Instant expiresAt
    ) {
        this(shareLinkId, shareToken, scenario, resourceType, resourceCode, resourceVersionId, resourceRevision,
                expiresAt, 0L, Map.of());
    }
}
