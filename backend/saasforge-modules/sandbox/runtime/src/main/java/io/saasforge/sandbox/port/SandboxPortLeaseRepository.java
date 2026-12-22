package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SandboxPortLeaseRepository {

    void insert(SandboxPortLeaseRecord lease);

    Optional<SandboxPortLeaseRecord> findActiveByLeaseId(SandboxRuntimeScope scope, Long sandboxId, String leaseId);

    List<SandboxPortLeaseRecord> findActiveBySessionVersion(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long providerSessionVersion);

    int revokeActiveBySessionVersion(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long providerSessionVersion,
            Instant revokedAt);

    boolean updateIfVersionMatches(SandboxPortLeaseRecord next, long expectedVersionNo);

    record SandboxPortLeaseRecord(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String providerCode,
            String providerBindingDigest,
            String providerSessionDigest,
            long providerSessionVersion,
            String leaseId,
            String targetPayload,
            Instant expiresAt,
            Instant revokedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
    }
}
