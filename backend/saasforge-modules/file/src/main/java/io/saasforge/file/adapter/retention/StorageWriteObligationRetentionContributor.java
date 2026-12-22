package io.saasforge.file.adapter.retention;

import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/** Existing retention dispatch, original physical file Hold namespace, no new scanner or timer. */
public final class StorageWriteObligationRetentionContributor implements RetentionCleanupContributor {
    public static final String TARGET_CODE = "file-storage-write-obligation";
    private final FileStorageOwner owner;
    private final RetentionPhysicalCleanupGuard physical;
    public StorageWriteObligationRetentionContributor(FileStorageOwner owner, RetentionPhysicalCleanupGuard physical) {
        this.owner = Objects.requireNonNull(owner);
        this.physical = Objects.requireNonNull(physical);
    }
    public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    public String targetCode() { return TARGET_CODE; }
    public String resourceTargetCode() { return InternalFileUploadRetentionContributor.TARGET_CODE; }
    public int order() { return 991; }
    public RetentionPolicyView policy() { return new RetentionPolicyView(TARGET_CODE, order(), RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, false); }
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        var rows = owner.findOrphans(context, cursor == null ? null : cursor.eligibleAt(), cursor == null ? null : cursor.resourceId(), limit);
        if (rows.isEmpty()) return RetentionCandidateBatch.empty();
        var last = rows.getLast();
        return new RetentionCandidateBatch(rows.stream().map(row -> new RetentionCandidate(row.identity().fileId(), RetentionAction.DELETE, row.reservedAt())).toList(),
                new RetentionCursor(last.reservedAt(), last.identity().fileId()), rows.size() == limit);
    }
    public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
        return apply(context, action, ids, null);
    }
    @Override
    public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids,
            RetentionPhysicalCleanupGuard.BatchLock batchLock) {
        if (action != RetentionAction.DELETE || ids == null || ids.isEmpty()) throw new IllegalArgumentException("Exact original file IDs required");
        if (context.dryRun()) return RetentionMutationResult.deleted(0);
        long deleted = 0;
        for (Long id : ids.stream().distinct().sorted().toList()) {
            boolean cleaned = batchLock == null
                    ? physical.executeIfNotHeld(context, resourceTargetCode(), id, () -> owner.cleanupOrphan(context, id, null))
                    : physical.executeWithProof(context, resourceTargetCode(), id, context.sourceAppId(), batchLock,
                            proof -> owner.cleanupOrphan(context, id, proof));
            if (cleaned) deleted++;
        }
        return RetentionMutationResult.deleted(deleted);
    }
}
