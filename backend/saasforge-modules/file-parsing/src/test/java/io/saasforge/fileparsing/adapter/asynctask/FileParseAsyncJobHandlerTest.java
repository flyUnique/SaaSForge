package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineResult;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageAwaitingCallback;
import io.saasforge.fileparsing.application.pipeline.FileParseStageFailedException;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseAsyncJobHandlerTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);

    @Test
    void convertsRemoteStageAwaitingCallbackIntoPreparedAsyncJobResult() {
        AsyncJob job = job();
        AsyncJobWaitingCallbackPreparation preparation = new AsyncJobWaitingCallbackPreparation(
                "file_parse_stage",
                Map.of(
                        "requestId", REQUEST_ID.toString(),
                        "stageCode", "PREPROCESS",
                        "stageAttempt", 1,
                        "inputDigest", INPUT_DIGEST
                )
        );
        FileParsePipelineOrchestrator orchestrator = mock(FileParsePipelineOrchestrator.class);
        when(orchestrator.run(job)).thenThrow(new FileParseRemoteStageAwaitingCallback(
                "waiting for file parse PREPROCESS callback",
                Map.of(
                        "requestId", REQUEST_ID.toString(),
                        "stageCode", "PREPROCESS",
                        "stageAttempt", 1,
                        "inputDigest", INPUT_DIGEST
                ),
                preparation
        ));
        FileParseAsyncJobHandler handler = new FileParseAsyncJobHandler(orchestrator);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_CALLBACK);
        assertThat(result.preparation()).isEqualTo(preparation);
        assertThat(result.resultPayload()).containsEntry("stageCode", FileParseStageCode.PREPROCESS.name());
        assertNoAuthorizationMaterial(result.resultPayload());
        assertNoAuthorizationMaterial(result.preparation().safePayload());
    }

    @Test
    void convertsWaitingConfirmationPipelineOutcomeIntoWaitingInputResult() {
        AsyncJob job = job();
        FileParsePipelineOrchestrator orchestrator = mock(FileParsePipelineOrchestrator.class);
        when(orchestrator.run(job)).thenReturn(FileParsePipelineResult.waitingForConfirmation(
                REQUEST_ID,
                7001L,
                2,
                Map.of("requestId", REQUEST_ID.toString(), "checkpointId", "7001")
        ));
        FileParseAsyncJobHandler handler = new FileParseAsyncJobHandler(orchestrator);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_INPUT);
        assertThat(result.resultPayload())
                .containsEntry("requestId", REQUEST_ID.toString())
                .containsEntry("checkpointId", "7001");
        assertThat(FileParsePipelineResult.waitingForConfirmation(
                REQUEST_ID,
                7001L,
                2,
                Map.of()
        ).requestStatus()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
    }

    @Test
    void convertsPersistedStageFailureIntoPermanentFailureResult() {
        AsyncJob job = job();
        FileParsePipelineOrchestrator orchestrator = mock(FileParsePipelineOrchestrator.class);
        when(orchestrator.run(job)).thenThrow(new FileParseStageFailedException("file parse stage failed: PREPROCESS"));
        FileParseAsyncJobHandler handler = new FileParseAsyncJobHandler(orchestrator);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("file parse stage failed: PREPROCESS");
    }

    @Test
    void preservesRetryableStageFailureForAsyncBackoff() {
        AsyncJob job = job();
        FileParsePipelineOrchestrator orchestrator = mock(FileParsePipelineOrchestrator.class);
        when(orchestrator.run(job)).thenThrow(new FileParseStageFailedException(
                "file parse stage failed: EXTRACT: PROVIDER_UNAVAILABLE",
                true
        ));
        FileParseAsyncJobHandler handler = new FileParseAsyncJobHandler(orchestrator);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).contains("PROVIDER_UNAVAILABLE");
    }

    @Test
    void preservesUpstreamRetryTimeInsteadOfApplyingShorterAsyncBackoff() {
        AsyncJob job = job();
        Instant retryAt = NOW.plusSeconds(30);
        FileParsePipelineOrchestrator orchestrator = mock(FileParsePipelineOrchestrator.class);
        when(orchestrator.run(job)).thenThrow(new FileParseStageFailedException(
                "file parse stage failed: EXTRACT: AI_PROVIDER_TIMEOUT",
                true,
                retryAt
        ));

        AsyncJobResult result = new FileParseAsyncJobHandler(orchestrator).handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isTrue();
        assertThat(result.nextRunAt()).isEqualTo(retryAt);
    }

    private static AsyncJob job() {
        return AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                FileParseRequestSubmissionService.JOB_TYPE,
                "FILE_PARSE_REQUEST",
                REQUEST_ID.toString(),
                Map.of(
                        "requestId", REQUEST_ID.toString(),
                        "inputFileCode", "file-input-1",
                        "inputDigest", INPUT_DIGEST
                ),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(10),
                "trace-1",
                NOW.minusSeconds(10)
        );
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
    }
}
