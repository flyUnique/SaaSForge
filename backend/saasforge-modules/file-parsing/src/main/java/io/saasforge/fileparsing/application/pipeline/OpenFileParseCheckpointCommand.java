package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record OpenFileParseCheckpointCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long asyncJobId,
        FileParseStageCode stageCode,
        int stageOrder,
        int stageAttempt,
        FileParseCheckpointType checkpointType,
        JsonNode checkpointPayload,
        Map<String, Object> safeSummary,
        Instant deadlineAt,
        String actorType,
        Long actorId,
        String actorRef
) {

    public OpenFileParseCheckpointCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        asyncJobId = FileParseWorkspaceCommandSupport.requireId(asyncJobId, "asyncJobId");
        stageCode = Objects.requireNonNull(stageCode, "stageCode must not be null");
        FileParseWorkspaceCommandSupport.requireNonNegative(stageOrder, "stageOrder");
        if (stageAttempt < 1) {
            throw new IllegalArgumentException("stageAttempt must be positive");
        }
        checkpointType = Objects.requireNonNull(checkpointType, "checkpointType must not be null");
        checkpointPayload = FileParseWorkspaceCommandSupport.safeJson(checkpointPayload);
        safeSummary = FileParseWorkspaceCommandSupport.safeMap(safeSummary);
        actorType = FileParseWorkspaceCommandSupport.requireText(actorType, "actorType");
        actorRef = FileParseWorkspaceCommandSupport.optionalText(actorRef, "actorRef");
    }
}
