package io.saasforge.fileparsing.application.checkpoint;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseCheckpointView(
        Long checkpointId,
        Long requestId,
        Long asyncJobId,
        FileParseStageCode stageCode,
        int stageOrder,
        int stageAttempt,
        FileParseCheckpointType checkpointType,
        FileParseCheckpointState state,
        Map<String, Object> safeSummary,
        long versionNo,
        Instant deadlineAt,
        Instant createdAt,
        String resolvedByType,
        Long resolvedById,
        String resolvedByRef,
        Instant resolvedAt
) {

    public FileParseCheckpointView {
        checkpointId = requireId(checkpointId, "checkpointId");
        requestId = requireId(requestId, "requestId");
        asyncJobId = requireId(asyncJobId, "asyncJobId");
        stageCode = Objects.requireNonNull(stageCode, "stageCode must not be null");
        if (stageOrder < 0 || stageAttempt < 1 || versionNo < 0) {
            throw new IllegalArgumentException("checkpoint order, attempt, and version must be valid");
        }
        checkpointType = Objects.requireNonNull(checkpointType, "checkpointType must not be null");
        state = Objects.requireNonNull(state, "state must not be null");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public static FileParseCheckpointView from(FileParseCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint must not be null");
        return new FileParseCheckpointView(
                checkpoint.checkpointId(),
                checkpoint.requestId(),
                checkpoint.asyncJobId(),
                checkpoint.stageCode(),
                checkpoint.stageOrder(),
                checkpoint.stageAttempt(),
                checkpoint.checkpointType(),
                checkpoint.state(),
                checkpoint.safeSummary(),
                checkpoint.versionNo(),
                checkpoint.deadlineAt(),
                checkpoint.createdAt(),
                checkpoint.resolvedByType(),
                checkpoint.resolvedById(),
                checkpoint.resolvedByRef(),
                checkpoint.resolvedAt()
        );
    }

    public static FileParseCheckpointView resolved(
            FileParseCheckpoint checkpoint,
            FileParseCheckpointState state,
            Map<String, Object> safeSummary,
            Long actorId,
            Instant resolvedAt
    ) {
        Objects.requireNonNull(checkpoint, "checkpoint must not be null");
        return new FileParseCheckpointView(
                checkpoint.checkpointId(),
                checkpoint.requestId(),
                checkpoint.asyncJobId(),
                checkpoint.stageCode(),
                checkpoint.stageOrder(),
                checkpoint.stageAttempt(),
                checkpoint.checkpointType(),
                Objects.requireNonNull(state, "state must not be null"),
                safeSummary,
                checkpoint.versionNo() + 1,
                checkpoint.deadlineAt(),
                checkpoint.createdAt(),
                "SYS_USER",
                requireId(actorId, "actorId"),
                null,
                Objects.requireNonNull(resolvedAt, "resolvedAt must not be null")
        );
    }

    private static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }
}
