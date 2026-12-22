package io.saasforge.app.metadatachange.web;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import java.time.Instant;

public record MetadataRevisionView(Long id, MetadataIdentity identity, long versionNo, Long predecessorId, MetadataOperation operation,
                               MetadataSnapshot snapshot, Long restoredFromRevisionId, Long changedBy, Long entryAppId, Long entryTenantId, Instant changedAt, boolean current, boolean canRestore,
                               String lifecycle, Boolean effective, String contentRevision, String restoreUnavailableReason) { }
