package io.saasforge.file.application;

import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.port.SystemFileStorageProof;

/** Test-only access to the owner-issued proof carrier; production has no public constructor. */
public final class StorageOperationFixture {
    public static FileStorageOperation operation(FileStorageOperation.Action action, StorageWriteObligation.Execution actor,
            StorageWriteObligation row, FileBinding binding, FileStorageOperation.StorageCleanup cleanup) {
        return new FileStorageOperation(action, actor, row.identity(), row.target(),
                row.dispatchToken() == null ? null : new StorageWriteObligation.Dispatch(row.identity(), row.target(), row.dispatchToken()),
                binding, cleanup);
    }
    public static FileStorageOperation copy(FileStorageOperation original, FileStorageOperation.Action action,
            StorageWriteObligation.Execution execution, SystemFileStorageProof proof, String purpose) {
        return new FileStorageOperation(action, execution, original.identity(), original.target(), original.dispatch(),
                original.validatedBinding(), original.cleanup(), original.signingPermit(), proof, purpose, original.objectVersion());
    }

    public static FileStorageOperation versionedDelete(StorageWriteObligation.Execution execution,
            StorageWriteObligation.Identity identity, StorageWriteObligation.Target target, long jobId, String objectVersion) {
        return new FileStorageOperation(FileStorageOperation.Action.DELETE, execution, identity, target, null, null,
                new FileStorageOperation.StorageCleanup(null, jobId, true), null, null, null, objectVersion);
    }

    private StorageOperationFixture() { }
}
