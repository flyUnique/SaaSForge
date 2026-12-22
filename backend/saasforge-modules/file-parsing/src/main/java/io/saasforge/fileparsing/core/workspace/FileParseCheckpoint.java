package io.saasforge.fileparsing.core.workspace;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.time.Instant;
import java.util.Map;

public record FileParseCheckpoint(
        Long checkpointId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long asyncJobId,
        FileParseStageCode stageCode,
        int stageOrder,
        int stageAttempt,
        FileParseCheckpointType checkpointType,
        FileParseCheckpointState state,
        JsonNode checkpointPayload,
        Map<String, Object> safeSummary,
        long versionNo,
        Instant deadlineAt,
        String createdByType,
        Long createdById,
        String createdByRef,
        Instant createdAt,
        String resolvedByType,
        Long resolvedById,
        String resolvedByRef,
        Instant resolvedAt
) {

    public FileParseCheckpoint {
        requireId(checkpointId, "checkpointId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireId(asyncJobId, "asyncJobId");
        if (stageCode == null || checkpointType == null || state == null) {
            throw new IllegalArgumentException("checkpoint stage, type, and state must not be null");
        }
        if (checkpointType == FileParseCheckpointType.ROUTE_CONFIRMATION && stageCode != FileParseStageCode.ROUTE) {
            throw new IllegalArgumentException("route confirmation requires the ROUTE stage");
        }
        if (stageOrder < 0 || stageAttempt < 1 || versionNo < 0) {
            throw new IllegalArgumentException("checkpoint order, attempt, and version must be valid");
        }
        checkpointPayload = checkpointPayload == null ? JsonNodeFactory.instance.objectNode() : checkpointPayload.deepCopy();
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        FileParseWorkspaceActorValidator.requireTrustedActor(createdByType, createdById, createdByRef);
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt must not be null");
        }
        boolean resolved = resolvedByType != null || resolvedById != null || resolvedByRef != null || resolvedAt != null;
        if (state == FileParseCheckpointState.OPEN && resolved) {
            throw new IllegalArgumentException("open checkpoint must not have resolution details");
        }
        if (state != FileParseCheckpointState.OPEN && (!resolved || resolvedAt == null || resolvedByType == null)) {
            throw new IllegalArgumentException("resolved checkpoint must have resolution details");
        }
        if (resolved) {
            FileParseWorkspaceActorValidator.requireTrustedActor(resolvedByType, resolvedById, resolvedByRef);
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
