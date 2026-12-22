package io.saasforge.file.adapter.retention;

import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.file.port.ObjectStoragePort;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Duration;
import java.util.List;

/** Physical IO only sees a committed, irreversible tombstone read in an independent transaction.
 * A crash/timeout/marker rollback leaves the same intent discoverable; deleteObject is idempotent.
 */
public final class FileObjectDeletionRetentionContributor implements RetentionCleanupContributor {
    public static final String TARGET_CODE="file-object-deletion";
    private final io.saasforge.file.application.FileStorageOwner storageOwner;
    private final FileObjectDeletionRepository intents;
    private final FileRepository files;
    private final ObjectStoragePort storage;
    private final TransactionTemplate transactions;
    private final io.saasforge.retention.port.RetentionPhysicalCleanupGuard physicalCleanup;
    public FileObjectDeletionRetentionContributor(FileObjectDeletionRepository intents,FileRepository files,
            ObjectStoragePort storage,PlatformTransactionManager manager,
            io.saasforge.retention.port.RetentionPhysicalCleanupGuard physicalCleanup) {
        this(intents, files, storage, manager, physicalCleanup, null);
    }
    public FileObjectDeletionRetentionContributor(FileObjectDeletionRepository intents, FileRepository files,
            ObjectStoragePort storage, PlatformTransactionManager manager,
            io.saasforge.retention.port.RetentionPhysicalCleanupGuard physicalCleanup,
            io.saasforge.file.application.FileStorageOwner storageOwner) {
        this.storageOwner = storageOwner;
        this.intents=java.util.Objects.requireNonNull(intents);
        this.files=java.util.Objects.requireNonNull(files);
        this.storage=java.util.Objects.requireNonNull(storage);
        this.transactions=new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.physicalCleanup=java.util.Objects.requireNonNull(physicalCleanup);
    }
    public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    public String targetCode() { return TARGET_CODE; }
    public String resourceTargetCode() { return InternalFileUploadRetentionContributor.TARGET_CODE; }
    public int order() { return 990; }
    public RetentionPolicyView policy() { return new RetentionPolicyView(TARGET_CODE,order(),RetentionAction.DELETE,Duration.ZERO,Duration.ZERO,false); }
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context,RetentionCursor cursor,int limit) {
        var rows=intents.findPending(context.tenantId(),context.sourceAppId(),context.cutoff(),cursor==null?null:cursor.eligibleAt(),cursor==null?null:cursor.resourceId(),limit);
        if(rows.isEmpty()) return RetentionCandidateBatch.empty();
        var last=rows.getLast();
        return new RetentionCandidateBatch(rows.stream().map(row -> new RetentionCandidate(row.fileId(),RetentionAction.DELETE,row.deletedAt())).toList(),
                new RetentionCursor(last.deletedAt(),last.fileId()),rows.size()==limit);
    }
    public RetentionMutationResult apply(RetentionCleanupContext context,RetentionAction action,List<Long> ids) {
        return apply(context, action, ids, null);
    }
    @Override
    public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids,
            RetentionPhysicalCleanupGuard.BatchLock batchLock) {
        if(action!=RetentionAction.DELETE || ids==null || ids.isEmpty()) throw new IllegalArgumentException("file deletion batch required");
        if(context.dryRun()) return RetentionMutationResult.deleted(0);
        if(context.currentJobId()==null || context.currentJobId()<=0) throw new IllegalArgumentException("actual cleanup job required");
        long deleted=0;
        for(Long id:ids.stream().distinct().sorted().toList()) {
            if (storageOwner != null && batchLock != null) {
                Long originalApp = storageOwner.originalApp(context.tenantId(), id);
                if (physicalCleanup.executeWithProof(context, resourceTargetCode(), id, originalApp, batchLock,
                        proof -> storageOwner.cleanupTombstone(context, id, intents, proof))) deleted++;
                continue;
            }
            if(physicalCleanup.executeIfNotHeld(context,resourceTargetCode(),id,() -> {
                if (storageOwner != null) {
                    Long originalApp = storageOwner.originalApp(context.tenantId(), id);
                    if (originalApp.equals(context.sourceAppId())) return storageOwner.cleanupTombstone(context, id, intents, null);
                    var originalScope = new RetentionCleanupContext(context.tenantId(), originalApp, context.currentJobId(),
                            context.now(), context.cutoff(), false, RetentionResourceScope.APP);
                    return physicalCleanup.tryExecuteIfNotHeld(originalScope, resourceTargetCode(), id,
                            () -> storageOwner.cleanupTombstone(context, id, intents, null));
                }
                var asset=transactions.execute(status -> {
                    var locked=files.findAssetByIdForUpdate(context.tenantId(),id).orElse(null);
                    return locked!=null && locked.status()==FileAssetStatus.DELETED && intents.isPending(context.tenantId(),context.sourceAppId(),id) ? locked : null;
                });
                if(asset==null) return false;
                // Terminal DELETED assets cannot acquire new bindings. No external IO joins a database transaction.
                storage.deleteObject(asset.objectKey());
                Boolean completed=transactions.execute(status -> {
                    files.findAssetByIdForUpdate(context.tenantId(),id).orElseThrow();
                    if(!intents.isPending(context.tenantId(),context.sourceAppId(),id)) return false;
                    intents.completed(context.tenantId(),context.sourceAppId(),id,context.currentJobId(),context.now());
                    return true;
                });
                return Boolean.TRUE.equals(completed);
            })) deleted++;
        }
        return RetentionMutationResult.deleted(deleted);
    }
}
