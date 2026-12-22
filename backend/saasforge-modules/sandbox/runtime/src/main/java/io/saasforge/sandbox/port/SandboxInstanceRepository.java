package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SandboxInstanceRepository {

    /** Atomically reserve identity in the same transaction as instance, operation and job insertion. */
    SandboxCreationIdentity reserveCreation(SandboxCreationIdentity request);

    default Optional<SandboxCreationIdentity> findCreation(SandboxRuntimeScope scope, String idempotencyKey) {
        return Optional.empty();
    }

    record SandboxCreationIdentity(SandboxRuntimeScope scope, String idempotencyKey, String requestDigest,
            Long sandboxId, String requestedByType, Long requestedById, String executionReference, Instant requestedAt) {
    }

    /** Explicit PLATFORM aggregate for telemetry; contains no tenant or instance identifiers. */
    java.util.Map<SandboxInstanceStatus, Long> countPlatformInstances(String providerCode);

    Optional<SandboxInstance> findById(SandboxRuntimeScope scope, Long id);

    Optional<SandboxInstance> findByIdForUpdate(SandboxRuntimeScope scope, Long id);

    List<SandboxInstance> findExpiredLive(Instant now, int limit);

    List<SandboxInstance> findPhysicalSessionsDue(Instant now, Instant renewBefore, int limit);

    List<SandboxInstance> findPage(
            SandboxRuntimeScope scope,
            SandboxInstanceStatus status,
            String providerCode,
            String ownerType,
            String ownerRef,
            Instant createdBefore,
            Long idBefore,
            int limit);

    void insert(SandboxInstance aggregate);

    boolean updateIfVersionMatches(SandboxInstance next, long expectedVersionNo);

    boolean updateProviderSessionIfMatches(
            SandboxInstance next,
            long expectedVersionNo,
            long expectedFencingToken,
            long expectedProviderSessionVersion,
            String expectedProviderSessionDigest);
}
