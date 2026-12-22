package io.saasforge.file.port;

import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.LegacyStorageReadPin;

import java.util.Optional;
import java.util.function.Supplier;

/** Owning predecessor proof lookup and completion receipt. Locked lookup participates in vault admission. */
public interface LegacyStorageReadPins {
    Optional<LegacyStorageReadPin> find(Long ownerTenantId, Long fileId, boolean lock);

    default void requireCompletedUpload(FileStorageOperation operation) {
        throw new FileAccessDeniedException("Predecessor upload completion unavailable");
    }

    default FileAsset publishCompletion(FileStorageOperation operation, LegacyUploadVerification verification,
            Supplier<FileAsset> publish) {
        throw new FileAccessDeniedException("Predecessor upload completion unavailable");
    }
}
