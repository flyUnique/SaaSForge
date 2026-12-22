package io.saasforge.file.adapter.retention;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalFileUploadCleanupRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public class InternalFileUploadRetentionContributor implements RetentionCleanupContributor {
    public static final String TARGET_CODE = "file-internal-upload";
    private static final RetentionPolicyView POLICY = new RetentionPolicyView(TARGET_CODE, 280, RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, false);
    private final io.saasforge.file.application.FileStorageOwner owner;
    private final InternalFileUploadCleanupRepository cleanup;
    private final FileRepository files;
    private final List<FileMutationGuard> guards;
    public InternalFileUploadRetentionContributor(InternalFileUploadCleanupRepository cleanup, FileRepository files,
            List<FileMutationGuard> guards) {
        this(cleanup, files, guards, null);
    }
    public InternalFileUploadRetentionContributor(InternalFileUploadCleanupRepository cleanup, FileRepository files,
            List<FileMutationGuard> guards, io.saasforge.file.application.FileStorageOwner owner) {
        this.owner = owner;
        this.cleanup = Objects.requireNonNull(cleanup); this.files = Objects.requireNonNull(files);
        this.guards = List.copyOf(guards);
    }
    public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    public String targetCode() { return TARGET_CODE; }
    public int order() { return POLICY.order(); }
    public RetentionPolicyView policy() { return POLICY; }
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        var candidates = cleanup.findCandidates(context.tenantId(), context.sourceAppId(), context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(), cursor == null ? null : cursor.resourceId(), limit);
        if (candidates.isEmpty()) return RetentionCandidateBatch.empty();
        var last = candidates.getLast();
        return new RetentionCandidateBatch(candidates.stream().map(asset -> new RetentionCandidate(asset.fileId(), RetentionAction.DELETE, asset.uploadExpiresAt())).toList(),
                new RetentionCursor(last.uploadExpiresAt(), last.fileId()), candidates.size() == limit);
    }
    @Transactional
    public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> resourceIds) {
        if (action != RetentionAction.DELETE) throw new IllegalArgumentException("Internal upload cleanup only deletes incomplete uploads");
        if (resourceIds == null || resourceIds.isEmpty()) throw new IllegalArgumentException("Upload IDs required");
        if (context.dryRun()) return RetentionMutationResult.deleted(0);
        if (owner != null && (context.currentJobId() == null || context.currentJobId() <= 0)) throw new IllegalArgumentException("Actual retention Job required");
        long deleted = 0;
        for (Long id : resourceIds) {
            if (owner != null) {
                var before = files.findAssetById(context.tenantId(), id).orElse(null);
                if (before == null) continue;
                owner.lockOwner(before);
            }
            var asset = files.findAssetByIdForUpdate(context.tenantId(), id).orElse(null);
            if (asset == null || asset.uploadMaximumBytes() == null || asset.uploadExpiresAt() == null || asset.uploadExpiresAt().isAfter(context.cutoff())
                    || (asset.status() != FileAssetStatus.PENDING_UPLOAD && asset.status() != FileAssetStatus.BLOCKED)) continue;
            var bindings = files.findAllActiveBindingsByFileIdForInternalExecution(context.tenantId(), id);
            if (bindings.size() != 1 || !bindings.getFirst().sourceAppId().equals(context.sourceAppId())) continue;
            var binding = bindings.getFirst();
            guards.forEach(guard -> guard.requireMutable(asset, binding, FileAccessAction.DELETE));
            // Commit the File tombstone first; file-object-deletion performs durable physical cleanup.
            files.saveAssetForObjectDeletion(asset.delete(context.now()), context.sourceAppId());
            files.saveBinding(binding.unbind(FileActorType.SYSTEM, null, owner == null ? "retention:" + TARGET_CODE : "retention-job:" + context.currentJobId(), context.now()));
            deleted++;
        }
        return RetentionMutationResult.deleted(deleted);
    }
}
