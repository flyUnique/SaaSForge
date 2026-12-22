package io.saasforge.sandbox.port;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Original viewer and exact accepted operations for an execution output. */
public record SandboxArtifactArchiveWitness(SecurityContext viewer, long fence, Instant deadline,
                                            Long statOperationId, List<Long> readOperationIds) {
    public SandboxArtifactArchiveWitness {
        Objects.requireNonNull(viewer, "viewer must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        if (fence < 0 || statOperationId == null || statOperationId <= 0) {
            throw new IllegalArgumentException("sandbox archive operation identity is invalid");
        }
        readOperationIds = List.copyOf(readOperationIds);
    }

    public Long terminalOperationId() {
        return readOperationIds.isEmpty() ? statOperationId : readOperationIds.getLast();
    }
}
