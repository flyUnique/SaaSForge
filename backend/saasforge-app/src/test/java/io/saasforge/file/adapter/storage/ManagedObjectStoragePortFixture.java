package io.saasforge.file.adapter.storage;

import io.saasforge.file.adapter.storage.tencent.ManagedTencentCosObjectStorage;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.StorageWriteRepository;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.util.function.Function;

/** Composes the normal router with an owned COS transport. */
public final class ManagedObjectStoragePortFixture {
    private ManagedObjectStoragePortFixture() { }

    public static ManagedObjectStoragePort withCosAdapter(StorageWriteRepository targets, StorageManagedCredentialPort credentials,
            Function<FileStorageOperation, StorageCredentialExecution> executions, Clock clock, TaskScheduler scheduler,
            Function<Target, ManagedTencentCosObjectStorage> cosFactory) {
        return new ManagedObjectStoragePort(targets, credentials, executions, clock, scheduler, cosFactory);
    }
}
