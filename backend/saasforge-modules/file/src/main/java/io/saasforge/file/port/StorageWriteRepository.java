package io.saasforge.file.port;

import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Target;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Mutations require the application service's transaction; lock before any lifecycle mutation. */
public interface StorageWriteRepository {
    Instant now();
    void registerTarget(Target target, Execution actor);
    Target globalTarget(Long revisionId);
    Optional<StorageWriteObligation> findByIdempotency(Execution actor, String idempotencyKey);
    /** Physical owner lookup after the file service has validated actual caller and binding. */
    Optional<StorageWriteObligation> findOriginalByFileForInternalExecution(Long ownerTenantId, Long fileId);
    void reserve(Identity identity, Execution actor);
    Optional<StorageWriteObligation> find(Identity identity, boolean lock);
    /** Exact File-owned reconciliation check for the original business role, with no storage dispatch. */
    boolean hasOutstandingBusinessWrite(Long tenantId, Long sourceAppId, String bizType, String bizId, String bizRole);
    List<StorageWriteObligation> findPending(Long tenantId, Long sourceAppId, Instant cutoff, Long afterId, int limit);
    List<StorageWriteObligation> findOrphans(Long tenantId, Long sourceAppId, Instant cutoff, Instant afterTime, Long afterFileId, int limit);
    List<String> findOpenSystemDirectReferences(Identity current, String encodedOwnerPrefix,
            String executionReferencePrefix, String directNoWireEvidence);
    void admit(Identity identity, UUID token, Instant deadline);
    void startDirectWire(Identity identity);
    void returned(Identity identity);
    void unknown(Identity identity);
    void drained(Identity identity, Execution actor, String evidence);
    void observed(Identity identity, ObjectMetadata metadata, Execution actor);
    void adopt(Identity identity, Execution actor);
    void claimCleanup(Identity identity, UUID token, Long jobId);
    void completeCleanup(Identity identity, Long executionJobId);
}
