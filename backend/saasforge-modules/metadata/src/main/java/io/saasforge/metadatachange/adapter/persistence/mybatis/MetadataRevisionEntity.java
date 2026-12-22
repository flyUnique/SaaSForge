package io.saasforge.metadatachange.adapter.persistence.mybatis;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import java.time.Instant;

public record MetadataRevisionEntity(Long id, String metadataScope, Long appId, Long tenantId, String resourceType, String resourceKey,
        long versionNo, Long predecessorId, String operation, Integer schemaVersion, String snapshotJson,
        String digest, Long restoredFromRevisionId, Long changedBy, Long entryAppId, Long entryTenantId, Instant changedAt) {
    public MetadataRevision toDomain() {
        return toDomain(schemaVersion == null ? null : new MetadataSnapshot(schemaVersion, snapshotJson, digest));
    }
    public MetadataRevision toDomain(MetadataSnapshot snapshot) {
        return new MetadataRevision(id, new MetadataIdentity(MetadataScope.valueOf(metadataScope), appId, tenantId, resourceType, resourceKey), versionNo, predecessorId, MetadataOperation.valueOf(operation),
                snapshot, restoredFromRevisionId, changedBy, entryAppId, entryTenantId, changedAt, null, null, String.valueOf(id), null);
    }
}
