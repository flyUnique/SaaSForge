package io.saasforge.file.port;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.domain.StorageWriteObligation.Execution;

/** Application ownership for selected managed direct File roles. */
public interface DirectFileStorageAuthority {
    boolean protects(String bizType, String bizRole);

    boolean protectsKey(String idempotencyKey);

    default boolean protects(String bizType, String bizRole, String idempotencyKey) {
        return protects(bizType, bizRole) || protectsKey(idempotencyKey);
    }

    /** Locks and checks the owner before File rows. The returned admission is valid only within that transaction. */
    Admission lockCurrent(Intent intent);

    /** Local recovery authority. It grants no reservation or object-store access. */
    default Admission lockConfirmedRecovery(Intent intent) {
        throw new FileAccessDeniedException("Confirmed direct File recovery is unavailable");
    }

    @FunctionalInterface
    interface Admission {
        void requireLive();
    }

    record Intent(Execution execution, ExpectedFileBinding binding, String idempotencyKey, Content content,
                  SystemFileStorageProof proof, String purpose) { }

    record Content(String contentType, long sizeBytes, String checksumSha256) { }
}
