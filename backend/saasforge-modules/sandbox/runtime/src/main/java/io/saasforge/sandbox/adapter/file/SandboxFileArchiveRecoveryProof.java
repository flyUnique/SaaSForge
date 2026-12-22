package io.saasforge.sandbox.adapter.file;

import io.saasforge.file.port.SystemFileStorageProof;

import java.util.Objects;

/** Authorizes local adoption of a confirmed archive without object-store access.
 * An absent termination operation requires the original live execution fence. */
public record SandboxFileArchiveRecoveryProof(SandboxFileArchiveProof archive, Long terminationOperationId)
        implements SystemFileStorageProof {
    public SandboxFileArchiveRecoveryProof {
        Objects.requireNonNull(archive, "archive must not be null");
        if (terminationOperationId != null && terminationOperationId <= 0) {
            throw new IllegalArgumentException("termination operation identity is required");
        }
    }
}
