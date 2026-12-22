package io.saasforge.managedfunction.application;

import java.time.Duration;

public record ManagedFunctionSessionCapabilities(
        boolean explicitCreate,
        boolean clientDefinedSessionId,
        boolean nativePauseResume,
        boolean preservesMemoryOnPause,
        boolean dynamicWorkspaceMount,
        Duration maximumSessionTtl,
        Duration maximumPauseDuration
) {

    public ManagedFunctionSessionCapabilities {
        maximumSessionTtl = positive(maximumSessionTtl, "maximumSessionTtl");
        maximumPauseDuration = positive(maximumPauseDuration, "maximumPauseDuration");
        if (preservesMemoryOnPause && !nativePauseResume) {
            throw new IllegalArgumentException("memory preservation requires native pause/resume");
        }
    }

    private static Duration positive(Duration value, String field) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }
}
