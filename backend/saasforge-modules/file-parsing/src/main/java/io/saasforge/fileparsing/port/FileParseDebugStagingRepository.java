package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FileParseDebugStagingRepository {
    /** Cleanup locks surviving source requests; a deleted source cannot make an orphan permanent. */
    void lockExistingSourceRequests(Scope scope, List<Long> requestIds);
    List<Long> sourceFileIds(Scope scope, List<Long> requestIds);
    void insert(FileParseDebugStaging value);
    /** Caller holds the actual Run lock. Includes pending/tombstoned owned files and inherited Case bytes. */
    default long reservedRunBytes(Scope scope,Long runId) { throw new UnsupportedOperationException("debug File budget facts unavailable"); }
    default void bindFlowOutput(Scope scope,Long stagingId,Long actualAttemptId,tools.jackson.databind.JsonNode snapshot) {
        throw new UnsupportedOperationException("debug Flow native File snapshot unavailable");
    }
    Optional<FileParseDebugStaging> find(Scope scope, String fileCode, boolean lock);
    Optional<FileParseDebugStaging> find(Scope scope, Long id);
    List<FileParseDebugStaging> candidates(Scope scope, Instant now, Instant afterTime, Long afterId, int limit);
    /** An owner release/retirement fact is mandatory even when a durable delete tombstone already exists. */
    boolean publishedDeletionAuthorized(FileParseDebugStaging value, Instant now);
    boolean beginOwnedDeletion(FileParseDebugStaging previous, Instant nextCleanupAt, Long cleanupJobId, Instant now);
    default boolean reclaimOcrOutput(FileParseDebugStaging previous, int attempt, String leaseToken, Instant leaseUntil) {
        throw new UnsupportedOperationException("debug OCR File handoff unavailable");
    }
    boolean transition(FileParseDebugStaging previous, State state, Instant nextCleanupAt, Long cleanupJobId, Instant now);
}
