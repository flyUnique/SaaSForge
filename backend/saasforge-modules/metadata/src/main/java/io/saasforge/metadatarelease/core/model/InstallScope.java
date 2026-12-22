package io.saasforge.metadatarelease.core.model;

import java.util.Objects;

public record InstallScope(
        ReleaseAccess access,
        Long installationId,
        long planRevision,
        ReleaseActor executor
) {
    public InstallScope {
        Objects.requireNonNull(access, "access must not be null");
        installationId = ReleaseModelRules.positive(installationId, "installationId");
        if (planRevision <= 0) {
            throw new IllegalArgumentException("planRevision must be positive");
        }
        Objects.requireNonNull(executor, "executor must not be null");
    }

    public InstallScope(ReleaseAccess access, Long installationId, long planRevision) {
        this(access, installationId, planRevision, access.actor());
    }

    public String executionReference() {
        return executor.executionReference() == null
                ? "metadata-release-installation:" + installationId
                : executor.executionReference();
    }
}
