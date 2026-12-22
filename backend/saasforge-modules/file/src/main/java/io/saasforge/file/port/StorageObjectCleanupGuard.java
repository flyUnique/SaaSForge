package io.saasforge.file.port;

import io.saasforge.file.domain.StorageWriteObligation;

/**
 * Required owner integration, called under the obligation lock in either an independent owner transaction
 * or the participating final credential-admission transaction.
 * Recheck committed file ownership, every App's live binding, Hold and published/current references.
 * All publication paths must take the obligation lock before making the file AVAILABLE.
 * Physical IO additionally runs inside the existing retention physical-cleanup Hold guard.
 */
@FunctionalInterface
public interface StorageObjectCleanupGuard {
    void requireCleanupAllowed(StorageWriteObligation obligation);
}
