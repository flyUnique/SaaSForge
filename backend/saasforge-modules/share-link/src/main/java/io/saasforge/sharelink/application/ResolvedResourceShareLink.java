package io.saasforge.sharelink.application;

import io.saasforge.sharelink.domain.ResourceShareExtensionPayloads;

import java.time.Instant;
import java.util.Map;

public record ResolvedResourceShareLink(
        Long shareLinkId,
        Long appId,
        String appCode,
        String appName,
        Long tenantId,
        String tenantCode,
        String tenantType,
        String tenantName,
        String scenario,
        String resourceType,
        String resourceCode,
        Long resourceVersionId,
        Integer resourceRevision,
        Instant expiresAt,
        Long createdBy,
        Map<String, Object> extensionPayload
) {

    public ResolvedResourceShareLink {
        extensionPayload = ResourceShareExtensionPayloads.normalize(extensionPayload);
    }

    public ResolvedResourceShareLink(
            Long shareLinkId,
            Long appId,
            String appCode,
            String appName,
            Long tenantId,
            String tenantCode,
            String tenantType,
            String tenantName,
            String scenario,
            String resourceType,
            String resourceCode,
            Long resourceVersionId,
            Integer resourceRevision,
            Instant expiresAt,
            Long createdBy
    ) {
        this(shareLinkId, appId, appCode, appName, tenantId, tenantCode, tenantType, tenantName, scenario,
                resourceType, resourceCode, resourceVersionId, resourceRevision, expiresAt, createdBy, Map.of());
    }
}
