package io.saasforge.fileparsing.adapter.metrics;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

public final class MicrometerFileParseMetrics implements FileParseMetrics {

    private static final String STAGE_DURATION_NAME = "saasforge.file.parsing.stage.duration";
    private static final String CHECKPOINT_COUNT_NAME = "saasforge.file.parsing.checkpoint.count";
    private static final String ARTIFACT_COUNT_NAME = "saasforge.file.parsing.artifact.count";
    private static final String CANDIDATE_ITEM_COUNT_NAME = "saasforge.file.parsing.candidate_item.count";
    private static final String NONE = "none";
    private static final String UNKNOWN = "unknown";

    private final MeterRegistry registry;

    public MicrometerFileParseMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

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
        Objects.requireNonNull(duration, "duration must not be null");
        Timer.builder(STAGE_DURATION_NAME)
                .tag("profile", requireTag(profileCode, "profileCode must not be blank"))
                .tag("stage", enumTag(stageCode))
                .tag("processor", requireTag(processorCode, "processorCode must not be blank"))
                .tag("target", enumTag(target))
                .tag("outcome", enumTag(outcome))
                .tag("error_class", errorClassTag(errorClass))
                .tag("error_code", errorClassTag(errorClass))
                .register(registry)
                .record(duration.isNegative() ? Duration.ZERO : duration);
    }

    @Override
    public void recordCheckpoint(
            String profileCode,
            FileParseStageCode stageCode,
            FileParseCheckpointType checkpointType,
            String outcome
    ) {
        Counter.builder(CHECKPOINT_COUNT_NAME)
                .tag("profile", requireTag(profileCode, "profileCode must not be blank"))
                .tag("stage", enumTag(stageCode))
                .tag("checkpoint_type", enumTag(checkpointType))
                .tag("outcome", requireTag(outcome, "outcome must not be blank"))
                .register(registry)
                .increment();
    }

    @Override
    public void recordArtifact(
            String profileCode,
            FileParseStageCode stageCode,
            FileParseArtifactRole artifactRole,
            long count
    ) {
        if (count <= 0) {
            return;
        }
        Counter.builder(ARTIFACT_COUNT_NAME)
                .tag("profile", requireTag(profileCode, "profileCode must not be blank"))
                .tag("stage", enumTag(stageCode))
                .tag("artifact_role", enumTag(artifactRole))
                .register(registry)
                .increment(count);
    }

    @Override
    public void recordCandidateItem(
            String profileCode,
            FileParseCandidateItemState state,
            long count
    ) {
        if (count <= 0) {
            return;
        }
        Counter.builder(CANDIDATE_ITEM_COUNT_NAME)
                .tag("profile", requireTag(profileCode, "profileCode must not be blank"))
                .tag("candidate_item_state", enumTag(state))
                .register(registry)
                .increment(count);
    }

    private static String enumTag(Enum<?> value) {
        return Objects.requireNonNull(value, "metric tag enum must not be null")
                .name()
                .toLowerCase(Locale.ROOT);
    }

    private static String requireTag(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }

    private static String errorClassTag(String errorClass) {
        if (errorClass == null || errorClass.isBlank() || NONE.equals(errorClass)) {
            return NONE;
        }
        String candidate = errorClass.trim();
        int colon = candidate.indexOf(':');
        if (colon >= 0) {
            candidate = candidate.substring(0, colon);
        }
        int lastDot = candidate.lastIndexOf('.');
        if (lastDot >= 0 && lastDot < candidate.length() - 1) {
            candidate = candidate.substring(lastDot + 1);
        }
        return candidate.matches("[A-Za-z][A-Za-z0-9_$]{0,120}") ? candidate : UNKNOWN;
    }
}
