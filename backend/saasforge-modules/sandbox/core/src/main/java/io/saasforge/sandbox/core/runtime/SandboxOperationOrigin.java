package io.saasforge.sandbox.core.runtime;

/** Immutable technical request origin, distinct from the eventual provider/worker executor. */
public record SandboxOperationOrigin(String actorType, Long actorId, String executionReference, String reason) {
    public SandboxOperationOrigin {
        if (!java.util.Set.of("SYS_USER", "CUSTOMER", "SYSTEM").contains(actorType == null ? "" : actorType)) {
            throw new IllegalArgumentException("sandbox requester must be SYS_USER, CUSTOMER or SYSTEM");
        }
        if (!actorType.equals("SYSTEM") && actorId == null) {
            throw new IllegalArgumentException("registered requester requires actorId");
        }
        if (actorId != null && actorId <= 0) {
            throw new IllegalArgumentException("actorId must be positive when present");
        }
        if (executionReference != null && (executionReference.isBlank() || executionReference.length() > 1000)) {
            throw new IllegalArgumentException("executionReference must contain 1 to 1000 characters");
        }
        if (actorId == null && executionReference == null) {
            throw new IllegalArgumentException("executionReference is required without actorId");
        }
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("reason must contain 1 to 500 characters");
        }
    }
}
