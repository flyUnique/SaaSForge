package io.saasforge.sandbox.provider;

import java.time.Instant;
import java.util.Objects;

/** Evidence passed by the delivery handler and verified against the owning persisted records. */
public record SandboxProviderJobProof(
        Long jobId,
        int attempt,
        Instant startedAt,
        SandboxProviderOperationIdentity operation,
        long operationFence,
        long operationVersion,
        String routeDigest,
        boolean reconciliation
) {
    public SandboxProviderJobProof {
        if (jobId == null || jobId <= 0 || attempt <= 0 || operationFence < 0 || operationVersion < 0) {
            throw new IllegalArgumentException("invalid sandbox Job proof");
        }
        Objects.requireNonNull(startedAt);
        Objects.requireNonNull(operation);
        Objects.requireNonNull(routeDigest);
    }
}
