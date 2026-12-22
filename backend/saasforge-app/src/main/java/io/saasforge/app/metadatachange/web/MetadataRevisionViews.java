package io.saasforge.app.metadatachange.web;

import io.saasforge.metadatachange.core.MetadataRevision;

public final class MetadataRevisionViews {
    private MetadataRevisionViews() { }
    public static MetadataRevisionView of(MetadataRevision r, Long currentId, boolean canRestore) {
        return new MetadataRevisionView(r.id(), r.identity(), r.versionNo(), r.predecessorId(), r.operation(), r.snapshot(),
                r.restoredFromRevisionId(), r.changedBy(), r.entryAppId(), r.entryTenantId(), r.changedAt(), r.id().equals(currentId),
                canRestore, r.lifecycle(), r.effective(), r.contentRevision(), r.restoreUnavailableReason());
    }
}
