package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SandboxEventRepository {

    void insert(SandboxEventRecord event);

    Optional<SandboxEventRecord> findBySequence(SandboxRuntimeScope scope, Long sandboxId, long sequence);

    List<SandboxEventRecord> findBySandboxIdAfterSequence(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long afterSequence,
            int limit);

    record SandboxEventRecord(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            long sequence,
            String providerEventId,
            String canonicalEventDigest,
            Long operationId,
            SandboxOperationType operationType,
            String preparedBindingDigest,
            String capabilityNonceDigest,
            long fencingToken,
            String payloadJson,
            Instant createdAt
    ) {
    }
}
