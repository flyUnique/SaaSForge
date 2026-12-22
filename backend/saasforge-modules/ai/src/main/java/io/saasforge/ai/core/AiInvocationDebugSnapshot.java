package io.saasforge.ai.core;

import java.time.Instant;
import java.util.Objects;

public record AiInvocationDebugSnapshot(
        Long id,
        Long sourceAppId,
        Long tenantId,
        Long invocationId,
        String requestDigest,
        String snapshotPayload,
        Instant createdAt
) {
    public AiInvocationDebugSnapshot {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(invocationId, "invocationId must not be null");
        Objects.requireNonNull(requestDigest, "requestDigest must not be null");
        snapshotPayload = snapshotPayload == null || snapshotPayload.isBlank() ? "{}" : snapshotPayload;
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
