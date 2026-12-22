package io.saasforge.file.application;

import java.util.Set;

public record DeleteExclusiveInternalArtifactsCommand(
        Long tenantId,
        String bizType,
        String bizId,
        Set<String> artifactRoles,
        Long sourceAppId,
        String executionReference
) {
    public DeleteExclusiveInternalArtifactsCommand {
        artifactRoles = Set.copyOf(artifactRoles);
        if (sourceAppId == null || sourceAppId < 1) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        if (executionReference == null || executionReference.isBlank()) {
            throw new IllegalArgumentException("executionReference must not be blank");
        }
    }
}
