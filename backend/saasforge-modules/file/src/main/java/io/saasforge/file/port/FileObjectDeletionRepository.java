package io.saasforge.file.port;

import java.time.Instant;
import java.util.List;

/** Durable cleanup of committed File tombstones, scoped through their original binding actions. */
public interface FileObjectDeletionRepository {
    record Pending(Long fileId, Instant deletedAt) { }
    List<Pending> findPending(Long tenantId, Long sourceAppId, Instant cutoff, Instant afterTime, Long afterId, int limit);
    boolean isPending(Long tenantId, Long sourceAppId, Long fileId);
    void completed(Long tenantId, Long sourceAppId, Long fileId, Long cleanupJobId, Instant now);
}
