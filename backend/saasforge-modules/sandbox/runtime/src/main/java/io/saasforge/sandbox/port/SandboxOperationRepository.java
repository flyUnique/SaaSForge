package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SandboxOperationRepository {

    Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id);

    Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id);

    Optional<SandboxOperation> findByIdempotencyKey(SandboxRuntimeScope scope, Long instanceId, String key);

    Optional<SandboxOperation> findLatestByType(SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type);

    /** An existence check, not an ID-ordered approximation of submission order. */
    boolean existsUnresolvedByType(SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type);

    boolean existsDefinitiveFailureByType(SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type);

    Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id);

    /** Automatic reconciliation candidates, filtered before applying the scan limit. */
    List<SandboxOperation> findUnknown(int limit);

    List<SandboxOperation> findPageBySandboxId(
            SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit);

    void insert(SandboxOperation aggregate, String requestJson);

    boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo);

    boolean advanceProviderEffect(
            SandboxRuntimeScope scope,
            Long operationId,
            long expectedEffectVersion,
            SandboxProviderEffectPhase expectedPhase,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest,
            Instant now
    );
}
