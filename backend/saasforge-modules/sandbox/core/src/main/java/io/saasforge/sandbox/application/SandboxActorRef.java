package io.saasforge.sandbox.application;

public record SandboxActorRef(String actorType, Long actorId, String executionReference) {

    public SandboxActorRef(String actorType, Long actorId) {
        this(actorType, actorId, null);
    }

    public SandboxActorRef {
        if (!java.util.Set.of("SYS_USER", "CUSTOMER", "SYSTEM").contains(actorType == null ? "" : actorType)) {
            throw new IllegalArgumentException("sandbox requester must be SYS_USER, CUSTOMER or SYSTEM");
        }
        if (!actorType.equals("SYSTEM") && actorId == null) {
            throw new IllegalArgumentException("registered requester requires actorId");
        }
        if (actorId != null && actorId <= 0) {
            throw new IllegalArgumentException("actorId must be positive when present");
        }
        if (actorId == null && (executionReference == null || executionReference.isBlank())) {
            throw new IllegalArgumentException("executionReference must not be blank when actorId is absent");
        }
        if (executionReference != null && executionReference.isBlank()) {
            throw new IllegalArgumentException("executionReference must not be blank");
        }
    }

    public static SandboxActorRef sysUser(Long userId) {
        return new SandboxActorRef("SYS_USER", userId);
    }

    public static SandboxActorRef customer(Long customerId) {
        return new SandboxActorRef("CUSTOMER", customerId);
    }
}
