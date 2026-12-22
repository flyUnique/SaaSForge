package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;

import java.util.Objects;

public record FileParseArtifactRelationWrite(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long parentArtifactId,
        Long childArtifactId,
        FileParseArtifactRelationType relationType,
        int relationOrder,
        String createdByType,
        Long createdById,
        String createdByRef
) {

    public FileParseArtifactRelationWrite {
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireId(parentArtifactId, "parentArtifactId");
        requireId(childArtifactId, "childArtifactId");
        relationType = Objects.requireNonNull(relationType, "relationType must not be null");
        if (relationOrder < 0) {
            throw new IllegalArgumentException("relationOrder must not be negative");
        }
        createdByType = requireText(createdByType, "createdByType");
        createdByRef = optionalText(createdByRef, "createdByRef");
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String optionalText(String value, String name) {
        if (value != null && (value.isBlank() || !value.equals(value.trim()))) {
            throw new IllegalArgumentException(name + " must not be blank when present");
        }
        return value;
    }
}
