package io.saasforge.fileparsing.core.workspace;

import java.time.Instant;

public record FileParseGroupItem(
        Long groupItemId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long groupId,
        Long artifactId,
        int itemOrder,
        FileParseGroupItemRole roleInGroup,
        String boundByType,
        Long boundById,
        String boundByRef,
        Instant boundAt
) {

    public FileParseGroupItem {
        requireId(groupItemId, "groupItemId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireId(groupId, "groupId");
        requireId(artifactId, "artifactId");
        if (itemOrder < 0) {
            throw new IllegalArgumentException("itemOrder must not be negative");
        }
        if (roleInGroup == null) {
            throw new IllegalArgumentException("roleInGroup must not be null");
        }
        FileParseWorkspaceActorValidator.requireTrustedActor(boundByType, boundById, boundByRef);
        if (boundAt == null) {
            throw new IllegalArgumentException("boundAt must not be null");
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
