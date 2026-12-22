package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;

import java.time.Instant;
import java.util.Objects;

/** Stores a port target for one immutable lease identity, independently from provider sessions. */
public interface SandboxPortTargetCodec {

    StoredTarget encode(Context context, SandboxProviderPortTarget target);

    SandboxProviderPortTarget decode(Context context, StoredTarget target);

    record Context(SandboxRuntimeScope scope, Long sandboxId, Long operationId, String leaseId,
            String providerCode, String providerBindingDigest, String providerSessionDigest,
            long providerSessionVersion, Instant expiresAt) {
        public Context {
            Objects.requireNonNull(scope, "scope must not be null");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
            if (sandboxId == null || sandboxId <= 0 || operationId == null || operationId <= 0
                    || providerSessionVersion < 0) {
                throw new IllegalArgumentException("invalid sandbox port target identity");
            }
            if (leaseId == null || leaseId.isBlank() || providerCode == null || providerCode.isBlank()
                    || providerBindingDigest == null || !providerBindingDigest.matches("sha256:[0-9a-f]{64}")
                    || providerSessionDigest == null || !providerSessionDigest.matches("sha256:[0-9a-f]{64}")) {
                throw new IllegalArgumentException("invalid sandbox port target binding");
            }
        }
    }

    record StoredTarget(String payload) {
        @Override
        public String toString() {
            return "StoredTarget[payload=[REDACTED]]";
        }

        public StoredTarget {
            if (payload == null || payload.isBlank()) {
                throw new IllegalArgumentException("sandbox port target payload is incomplete");
            }
        }
    }
}
