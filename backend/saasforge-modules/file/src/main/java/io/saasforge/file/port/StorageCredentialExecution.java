package io.saasforge.file.port;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

/** Typed current execution supplied by the owning application, never a request DTO or parsed reference. */
public sealed interface StorageCredentialExecution {
    SecurityContext context();

    record Session(SecurityContext context) implements StorageCredentialExecution {
        public Session { Objects.requireNonNull(context); }
    }

    record OwnedSystem(SecurityContext context, SystemFileStorageProof proof) implements StorageCredentialExecution {
        public OwnedSystem {
            Objects.requireNonNull(context);
            Objects.requireNonNull(proof);
        }
    }

    /** Actual cleanup scope. The operation must carry the active coordinator and physical Hold proof. */
    record InheritedRetention(SecurityContext context) implements StorageCredentialExecution {
        public InheritedRetention { Objects.requireNonNull(context); }
    }

    /** Independently guarded running retention attempt, distinct from the original cleanup claim Job. */
    record Retention(SecurityContext context, Long jobId, Long jobTenantId, Long jobAppId,
                     int attempt, Instant startedAt) implements StorageCredentialExecution {
        public Retention {
            Objects.requireNonNull(context);
            if (jobId == null || jobId <= 0 || jobTenantId == null || jobTenantId <= 0 || attempt < 1)
                throw new IllegalArgumentException("Exact retention attempt required");
            Objects.requireNonNull(startedAt);
        }
    }
}
