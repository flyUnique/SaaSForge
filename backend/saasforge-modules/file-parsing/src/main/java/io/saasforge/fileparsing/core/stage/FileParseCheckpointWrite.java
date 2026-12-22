package io.saasforge.fileparsing.core.stage;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;

import java.time.Instant;
import java.util.Map;

public record FileParseCheckpointWrite(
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
}
