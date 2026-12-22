package io.saasforge.sharelink.application;

import io.saasforge.sharelink.domain.ResourceShareExtensionPayloads;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record CreateResourceShareLinkCommand(
        String scenario,
        String resourceType,
        String resourceCode,
        Long resourceVersionId,
        Integer resourceRevision,
        Instant expiresAt,
        Map<String, Object> extensionPayload
) {

    public CreateResourceShareLinkCommand {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(resourceType, "resourceType");
        Objects.requireNonNull(resourceCode, "resourceCode");
        extensionPayload = ResourceShareExtensionPayloads.normalize(extensionPayload);
    }

    public CreateResourceShareLinkCommand(
            String scenario,
            String resourceType,
            String resourceCode,
            Long resourceVersionId,
            Integer resourceRevision,
            Instant expiresAt
    ) {
        this(scenario, resourceType, resourceCode, resourceVersionId, resourceRevision, expiresAt, Map.of());
    }
}
