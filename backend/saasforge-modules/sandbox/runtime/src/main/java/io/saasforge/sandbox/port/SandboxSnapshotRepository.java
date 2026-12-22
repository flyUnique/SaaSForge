package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Optional;

public interface SandboxSnapshotRepository {

    void insert(SandboxSnapshotRecord snapshot);

    Optional<SandboxSnapshotRecord> findById(SandboxRuntimeScope scope, Long id);

    boolean updateIfVersionMatches(SandboxSnapshotRecord next, long expectedVersionNo);

    record SandboxSnapshotRecord(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String name,
            String providerSnapshotId,
            String digest,
            String status,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
    }
}
