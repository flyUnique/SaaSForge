package io.saasforge.fileparsing.core.workspace;

import java.time.Instant;

public record FileParseArtifactRelation(
        Long relationId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long parentArtifactId,
        Long childArtifactId,
        FileParseArtifactRelationType relationType,
        int relationOrder,
        String createdByType,
        Long createdById,
        String createdByRef,
        Instant createdAt
) {

    public FileParseArtifactRelation {
        requireId(relationId, "relationId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireId(parentArtifactId, "parentArtifactId");
        requireId(childArtifactId, "childArtifactId");
        if (parentArtifactId.equals(childArtifactId)) {
            throw new IllegalArgumentException("artifact relation cannot reference itself");
        }
        if (relationType == null) {
            throw new IllegalArgumentException("relationType must not be null");
        }
        if (relationOrder < 0) {
            throw new IllegalArgumentException("relationOrder must not be negative");
        }
        FileParseWorkspaceActorValidator.requireTrustedActor(createdByType, createdById, createdByRef);
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt must not be null");
        }
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
