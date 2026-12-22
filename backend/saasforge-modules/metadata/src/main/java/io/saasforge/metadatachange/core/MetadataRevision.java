package io.saasforge.metadatachange.core;

import java.time.Instant;

public record MetadataRevision(Long id, MetadataIdentity identity, long versionNo, Long predecessorId,
                               MetadataOperation operation, MetadataSnapshot snapshot, Long restoredFromRevisionId,
                               Long changedBy, Long entryAppId, Long entryTenantId, Instant changedAt,
                               String lifecycle, Boolean effective, String contentRevision,
                               String restoreUnavailableReason) {
}
