package io.saasforge.fileparsing.adapter.metrics;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerFileParseMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerFileParseMetrics metrics = new MicrometerFileParseMetrics(registry);

    @Test
    void recordsStageDurationWithOnlyLowCardinalityFileParsingTags() {
        metrics.recordStage(
                "sample-document",
                FileParseStageCode.EXTRACT,
                "ocr.default",
                FileParseExecutionTarget.IN_PROCESS,
                FileParseStageOutcome.SUCCEEDED,
                null,
                Duration.ofMillis(35)
        );

        Meter meter = registry.get("saasforge.file.parsing.stage.duration")
                .tag("profile", "sample-document")
                .tag("stage", "extract")
                .tag("processor", "ocr.default")
                .tag("target", "in_process")
                .tag("outcome", "succeeded")
                .tag("error_class", "none")
                .tag("error_code", "none")
                .timer();
        assertThat(meter.measure()).anySatisfy(measurement ->
                assertThat(measurement.getValue()).isEqualTo(1.0));
        assertThat(meter.getId().getTags())
                .extracting(Tag::getKey)
                .containsExactlyInAnyOrder(
                        "profile",
                        "stage",
                        "processor",
                        "target",
                        "outcome",
                        "error_class",
                        "error_code"
                );
        assertThat(meter.getId().getTags())
                .extracting(Tag::getKey)
                .doesNotContain(
                        "request_id",
                        "job_id",
                        "biz_id",
                        "biz_type",
                        "file_code",
                        "tenant_id"
                );
    }

    @Test
    void recordsExceptionClassAsBoundedErrorClassWithoutExceptionMessage() {
        metrics.recordStage(
                "sample-document",
                FileParseStageCode.EXTRACT,
                "ocr.default",
                FileParseExecutionTarget.SANDBOX,
                FileParseStageOutcome.FAILED,
                IllegalStateException.class.getName() + ": request 301 failed",
                Duration.ofMillis(10)
        );

        assertThat(registry.get("saasforge.file.parsing.stage.duration")
                .tag("error_class", "IllegalStateException")
                .timer()
                .count()).isEqualTo(1);
    }

    @Test
    void recordsCheckpointArtifactAndCandidateCountMetricsWithLowCardinalityTags() {
        metrics.recordCheckpoint(
                "sample-document",
                FileParseStageCode.PREPROCESS,
                FileParseCheckpointType.GROUP_CONFIRMATION,
                "opened"
        );
        metrics.recordArtifact(
                "sample-document",
                FileParseStageCode.PREPROCESS,
                FileParseArtifactRole.PREPROCESS_PAGE,
                3
        );
        metrics.recordCandidateItem(
                "sample-document",
                FileParseCandidateItemState.READY,
                2
        );

        assertThat(registry.get("saasforge.file.parsing.checkpoint.count")
                .tag("profile", "sample-document")
                .tag("stage", "preprocess")
                .tag("checkpoint_type", "group_confirmation")
                .tag("outcome", "opened")
                .counter()
                .count()).isEqualTo(1);
        assertThat(registry.get("saasforge.file.parsing.artifact.count")
                .tag("profile", "sample-document")
                .tag("stage", "preprocess")
                .tag("artifact_role", "preprocess_page")
                .counter()
                .count()).isEqualTo(3);
        assertThat(registry.get("saasforge.file.parsing.candidate_item.count")
                .tag("profile", "sample-document")
                .tag("candidate_item_state", "ready")
                .counter()
                .count()).isEqualTo(2);
    }
}
