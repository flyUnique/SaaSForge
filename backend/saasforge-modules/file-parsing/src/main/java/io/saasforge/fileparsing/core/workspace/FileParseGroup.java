package io.saasforge.fileparsing.core.workspace;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public record FileParseGroup(
        Long groupId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        String groupCode,
        String groupType,
        int groupOrder,
        FileParseGroupState state,
        BigDecimal confidence,
        Map<String, Object> safeSummary,
        long versionNo,
        String createdByType,
        Long createdById,
        String createdByRef,
        Instant createdAt,
        String updatedByType,
        Long updatedById,
        String updatedByRef,
        Instant updatedAt
) {

    public FileParseGroup {
        requireId(groupId, "groupId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireText(groupCode, "groupCode");
        requireText(groupType, "groupType");
        if (groupOrder < 0 || versionNo < 0) {
            throw new IllegalArgumentException("groupOrder and versionNo must not be negative");
        }
        if (state == null) {
            throw new IllegalArgumentException("state must not be null");
        }
        if (confidence != null && (confidence.signum() < 0 || confidence.compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException("confidence must be between zero and one");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        FileParseWorkspaceActorValidator.requireTrustedActor(createdByType, createdById, createdByRef);
        FileParseWorkspaceActorValidator.requireTrustedActor(updatedByType, updatedById, updatedByRef);
        if (createdAt == null || updatedAt == null) {
            throw new IllegalArgumentException("group timestamps must not be null");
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
