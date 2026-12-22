package io.saasforge.sandbox.core.runtime;

import java.util.Set;

public enum SandboxProviderEffectPhase {
    NOT_STARTED,
    CONTROL_PLANE_PENDING,
    CONTROL_PLANE_CONFIRMED,
    DATA_PLANE_PENDING,
    DATA_PLANE_CONFIRMED,
    CLEANUP_PENDING,
    COMPLETE,
    RECONCILING;

    public boolean canAdvanceTo(SandboxProviderEffectPhase next) {
        return allowedNextPhases().contains(next);
    }

    private Set<SandboxProviderEffectPhase> allowedNextPhases() {
        return switch (this) {
            case NOT_STARTED -> Set.of(CONTROL_PLANE_PENDING, DATA_PLANE_PENDING, RECONCILING);
            case CONTROL_PLANE_PENDING -> Set.of(CONTROL_PLANE_CONFIRMED, RECONCILING);
            case CONTROL_PLANE_CONFIRMED -> Set.of(
                    DATA_PLANE_PENDING,
                    CLEANUP_PENDING,
                    COMPLETE,
                    RECONCILING
            );
            case DATA_PLANE_PENDING -> Set.of(DATA_PLANE_CONFIRMED, RECONCILING);
            case DATA_PLANE_CONFIRMED -> Set.of(
                    CONTROL_PLANE_PENDING,
                    CLEANUP_PENDING,
                    COMPLETE,
                    RECONCILING
            );
            case CLEANUP_PENDING -> Set.of(COMPLETE, RECONCILING);
            case RECONCILING -> Set.of(
                    CONTROL_PLANE_PENDING,
                    CONTROL_PLANE_CONFIRMED,
                    DATA_PLANE_PENDING,
                    DATA_PLANE_CONFIRMED,
                    CLEANUP_PENDING
            );
            case COMPLETE -> Set.of();
        };
    }
}
