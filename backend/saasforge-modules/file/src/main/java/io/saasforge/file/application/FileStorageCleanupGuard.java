package io.saasforge.file.application;

import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.StorageObjectCleanupGuard;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionHoldLookup;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Invoked under the original obligation lock; external Hold serialization also covers the actual DELETE. */
public final class FileStorageCleanupGuard implements StorageObjectCleanupGuard {
    private final FileRepository files;
    private final List<FileMutationGuard> guards;
    private final RetentionHoldLookup holds;
    private final Clock clock;

    public FileStorageCleanupGuard(FileRepository files, List<FileMutationGuard> guards, RetentionHoldLookup holds, Clock clock) {
        this.files = Objects.requireNonNull(files);
        this.guards = List.copyOf(guards);
        this.holds = Objects.requireNonNull(holds);
        this.clock = Objects.requireNonNull(clock);
    }

    public void requireCleanupAllowed(StorageWriteObligation row) {
        var identity = row.identity();
        var now = clock.instant();
        var context = new RetentionCleanupContext(identity.ownerTenantId(), identity.sourceAppId(), row.cleanupJobId(), now, now, false, RetentionResourceScope.APP);
        if (!holds.heldResourceIds(context, "file-internal-upload", Set.of(identity.fileId()), now).isEmpty())
            throw new FileValidationException("Original storage object is held");
        var asset = files.findAssetByIdForUpdate(identity.ownerTenantId(), identity.fileId()).orElse(null);
        if (!files.findAllActiveBindingsByFileIdForInternalExecution(identity.ownerTenantId(), identity.fileId()).isEmpty())
            throw new FileValidationException("Committed file bindings retain original object");
        if (asset == null) return;
        if (!asset.fileCode().equals(identity.fileCode()) || !asset.objectKey().equals(identity.objectKey())
                || asset.status() != FileAssetStatus.DELETED)
            throw new FileValidationException("Committed owner retains original object");
        var bindings = files.findAllBindingsByFileIdForCleanup(identity.ownerTenantId(), identity.fileId());
        if (bindings.stream().noneMatch(binding -> binding.bindingId().equals(identity.bindingId())))
            throw new FileValidationException("Original deletion binding is unavailable");
        bindings.forEach(binding -> guards.forEach(guard -> guard.requireMutable(asset, binding, FileAccessAction.DELETE)));
    }
}
