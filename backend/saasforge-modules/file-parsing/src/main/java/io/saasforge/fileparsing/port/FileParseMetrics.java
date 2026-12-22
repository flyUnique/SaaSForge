package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;

import java.time.Duration;
import java.util.Objects;

public interface FileParseMetrics {

    void recordStage(
            String profileCode,
            FileParseStageCode stageCode,
            String processorCode,
            FileParseExecutionTarget target,
            FileParseStageOutcome outcome,
            String errorClass,
            Duration duration
    );

    default void recordCheckpoint(
            String profileCode,
            FileParseStageCode stageCode,
            FileParseCheckpointType checkpointType,
            String outcome
    ) {
        requireText(profileCode, "profileCode must not be blank");
        Objects.requireNonNull(stageCode, "stageCode must not be null");
        Objects.requireNonNull(checkpointType, "checkpointType must not be null");
        requireText(outcome, "outcome must not be blank");
    }

    default void recordArtifact(
            String profileCode,
            FileParseStageCode stageCode,
            FileParseArtifactRole artifactRole,
            long count
    ) {
        requireText(profileCode, "profileCode must not be blank");
        Objects.requireNonNull(stageCode, "stageCode must not be null");
        Objects.requireNonNull(artifactRole, "artifactRole must not be null");
    }

    default void recordCandidateItem(
            String profileCode,
            FileParseCandidateItemState state,
            long count
    ) {
        requireText(profileCode, "profileCode must not be blank");
        Objects.requireNonNull(state, "state must not be null");
    }

    static FileParseMetrics noop() {
        return Noop.INSTANCE;
    }

    enum Noop implements FileParseMetrics {
        INSTANCE;

        @Override
        public void recordStage(
                String profileCode,
                FileParseStageCode stageCode,
                String processorCode,
                FileParseExecutionTarget target,
                FileParseStageOutcome outcome,
                String errorClass,
                Duration duration
        ) {
            requireText(profileCode, "profileCode must not be blank");
            Objects.requireNonNull(stageCode, "stageCode must not be null");
            requireText(processorCode, "processorCode must not be blank");
            Objects.requireNonNull(target, "target must not be null");
            Objects.requireNonNull(outcome, "outcome must not be null");
            Objects.requireNonNull(duration, "duration must not be null");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
