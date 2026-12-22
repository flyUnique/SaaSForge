package io.saasforge.fileparsing.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageCompletionService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseSafeError;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageCompletionArtifacts;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseStageResultWritebackHandlerTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);
    private static final String OUTPUT_CHECKSUM = "3".repeat(64);
    private static final String OUTPUT_DIGEST =
            "sha256:8f7fa43840282eb79620c982537413fd292a1beaef9d35808c2f6b4f9a4beafc";

    @Test
    void handlesStrictFailedCompletionAndMarksReceiptFailed() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceipt());
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        null,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.failed(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                new FileParseSafeError("REMOTE_REJECTED", "provider rejected request", false),
                Map.of("providerErrorCode", "REMOTE_REJECTED")
        ));

        AsyncJobWritebackDecision decision = handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        );

        assertThat(handler.jobType()).isEqualTo(FileParseRequestSubmissionService.JOB_TYPE);
        assertThat(handler.evidenceStepName(context())).isEqualTo("cloud-function-1-extract");
        assertThat(decision.jobResult().outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(decision.jobResult().retryable()).isFalse();
        assertThat(decision.jobResult().errorMessage()).isEqualTo("managed function invocation was rejected");
        assertThat(decision.jobResult().resultPayload()).containsEntry("errorCode", "REMOTE_REJECTED");
        assertThat(decision.safeEvidence()).containsEntry("receiptId", "5001");
        assertThat(decision.safeEvidence()).containsEntry("invocationCode", "fp-5001");
        assertThat(decision.safeEvidence()).containsEntry("stageCode", "EXTRACT");
        assertThat(decision.safeEvidence()).containsEntry("errorCode", "REMOTE_REJECTED");
        assertNoAuthorizationMaterial(decision.safeEvidence());

        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(receipts.current.errorCode()).isEqualTo("REMOTE_REJECTED");
        assertThat(receipts.current.retryable()).isFalse();
        assertThat(receipts.current.completedAt()).isEqualTo(NOW);
        assertThat(receipts.current.safeMetrics())
                .containsEntry("errorCode", "REMOTE_REJECTED")
                .containsEntry("retryable", false);
    }

    @Test
    void sanitizesRemoteFailedCompletionBeforeMarkingReceiptAndReturningResult() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceipt());
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        null,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.failed(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                new FileParseSafeError(
                        "SECRET_TOKEN_CODE",
                        "remote failed with token=secret-value at /var/private/input.pdf",
                        false
                ),
                Map.of("providerErrorCode", "SECRET_TOKEN_CODE", "durationMs", 1200)
        ));

        AsyncJobWritebackDecision decision = handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        );

        assertThat(decision.jobResult().outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(decision.jobResult().retryable()).isFalse();
        assertThat(decision.jobResult().errorMessage()).isEqualTo("managed function stage failed");
        assertThat(decision.jobResult().resultPayload()).containsEntry("errorCode", "REMOTE_FAILED");
        assertNoRemoteFailureMaterial(decision.jobResult().resultPayload());
        assertThat(decision.safeEvidence()).containsEntry("errorCode", "REMOTE_FAILED");
        assertNoRemoteFailureMaterial(decision.safeEvidence());

        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(receipts.current.errorCode()).isEqualTo("REMOTE_FAILED");
        assertThat(receipts.current.retryable()).isFalse();
        assertThat(receipts.current.safeMetrics())
                .containsEntry("errorCode", "REMOTE_FAILED")
                .containsEntry("retryable", false);
        assertNoRemoteFailureMaterial(receipts.current.safeMetrics());
    }

    @Test
    void directCompletionRejectsUnverifiedArtifactsAndRetainsArtifactFreeSuccess() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload(false));
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        CompletedArtifactRef artifact = completedArtifact();
        Map<String, Object> unverified = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(artifact),
                OUTPUT_DIGEST,
                Map.of("artifactCount", 1, "extractedCandidate", Map.of("privateField", "private-value")),
                Map.of("durationMs", 1200)
        ));

        assertThatThrownBy(() -> handler.handle(waitingJob(),
                new AsyncJobWritebackCommand(context(), unverified, "sha256:unverified", NOW)))
                .hasMessageContaining("current versioned verification");
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);

        String digest = FileParseStageCompletionArtifacts.aggregateOutputDigest(List.of());
        var completionPayload = codec.encodeCompletion(StageCompletion.succeeded("fp-5001", REQUEST_ID,
                FileParseStageCode.EXTRACT, 1, List.of(), digest,
                Map.of("extractedCandidate", Map.of("privateField", "private-value")), Map.of("durationMs", 1200)));
        AsyncJobWritebackDecision decision = handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        );

        assertThat(decision.continuesExecution()).isTrue();
        assertThat(decision.jobResult().resultPayload().toString()).doesNotContain("privateField", "private-value");
        var stageOutput = receipts.findStageOutput(TENANT_ID, SOURCE_APP_ID, 5001L).orElseThrow();
        assertThat(stageOutput.payload()).contains("privateField", "private-value");
        assertThat(stageOutput.toString()).doesNotContain("privateField", "private-value");
        var decodedOutput = new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper())
                .decode(stageOutput.payload());
        assertThat(decodedOutput.path("payload").path("extractedCandidate").path("privateField").asText())
                .isEqualTo("private-value");
        assertThat(decision.jobResult().outcome()).isEqualTo(AsyncJobResultOutcome.CONTINUE);
        assertThat(decision.jobResult().resultPayload())
                .containsEntry("stageCode", "EXTRACT")
                .containsEntry("stageAttempt", 1)
                .containsEntry("outputDigest", digest)
                .containsEntry("artifactCount", 0);
        assertThat(decision.safeEvidence())
                .containsEntry("receiptId", "5001")
                .containsEntry("invocationCode", "fp-5001")
                .containsEntry("stageCode", "EXTRACT")
                .containsEntry("status", FileParseStageOutcome.SUCCEEDED.name())
                .containsEntry("outputDigest", digest);
        assertNoAuthorizationMaterial(decision.safeEvidence());

        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
        assertThat(receipts.current.outputDigest()).isEqualTo(digest.substring("sha256:".length()));
        assertThat(receipts.current.completedAt()).isEqualTo(NOW);
        assertThat(receipts.current.safeMetrics()).containsEntry("durationMs", 1200);
        assertThat(receipts.current.outputArtifactRefs()).isEmpty();
        verifyNoInteractions(internalArtifacts);
    }

    @Test
    void rejectsSuccessfulCompletionWithSubstitutedPreparedUpload() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload());
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(new CompletedArtifactRef(
                        "file-output-substituted",
                        "EXTRACTED_JSON",
                        "application/json",
                        128L,
                        OUTPUT_CHECKSUM
                )),
                OUTPUT_DIGEST,
                Map.of(),
                Map.of()
        ));

        assertThatThrownBy(() -> handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prepared output upload");

        verifyNoInteractions(internalArtifacts);
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
    }

    @Test
    void rejectsSuccessfulCompletionWhenOutputDigestDoesNotMatchCompletedArtifacts() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload());
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(completedArtifact()),
                "sha256:" + "9".repeat(64),
                Map.of(),
                Map.of()
        ));

        assertThatThrownBy(() -> handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("output digest");

        verifyNoInteractions(internalArtifacts);
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
    }

    @Test
    void duplicateSuccessCallbackWithSameDigestIsIdempotentAndDifferentDigestConflicts() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(succeededReceipt(OUTPUT_DIGEST.substring("sha256:".length())));
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseRemoteStageCompletionService completionService = new FileParseRemoteStageCompletionService(receipts,
                        null,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions());
        StageCompletion sameDigest = StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(completedArtifact()),
                OUTPUT_DIGEST,
                Map.of("artifactCount", 1),
                Map.of()
        );

        AsyncJobWritebackDecision sameDecision = completionService.complete(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), codec.encodeCompletion(sameDigest), "sha256:writeback-1", NOW),
                sameDigest
        );

        assertThat(sameDecision.continuesExecution()).isTrue();
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);

        StageCompletion differentDigest = StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(completedArtifact()),
                "sha256:" + "9".repeat(64),
                Map.of("artifactCount", 1),
                Map.of()
        );
        assertThatThrownBy(() -> completionService.complete(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), codec.encodeCompletion(differentDigest), "sha256:writeback-2", NOW),
                differentDigest
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate success callback conflicts");
    }

    @Test
    void artifactFreePartialSuccessContinuesSameJob() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithTwoOutputUploads());
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        StageCompletion completion = new StageCompletion(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                FileParseStageOutcome.PARTIALLY_SUCCEEDED,
                List.of(),
                FileParseStageCompletionArtifacts.aggregateOutputDigest(List.of()),
                Map.of("readyArtifactCount", 0),
                Map.of("warningCount", 1),
                null
        );

        AsyncJobWritebackDecision decision = handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), codec.encodeCompletion(completion), "sha256:writeback", NOW)
        );

        assertThat(decision.continuesExecution()).isTrue();
        assertThat(decision.jobResult().outcome()).isEqualTo(AsyncJobResultOutcome.CONTINUE);
        assertThat(decision.jobResult().resultPayload())
                .containsEntry("stageCode", "EXTRACT")
                .containsEntry("status", FileParseStageOutcome.PARTIALLY_SUCCEEDED.name())
                .containsEntry("artifactCount", 0);
        assertThat(decision.safeEvidence())
                .containsEntry("status", FileParseStageOutcome.PARTIALLY_SUCCEEDED.name())
                .containsEntry("artifactCount", 0);
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
        assertThat(receipts.current.safeMetrics())
                .containsEntry("warningCount", 1)
                .containsEntry("stageOutcome", FileParseStageOutcome.PARTIALLY_SUCCEEDED.name());
        verifyNoInteractions(internalArtifacts);
    }

    @Test
    void rejectsSuccessfulCompletionWithUnknownOutputUpload() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload());
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        CompletedArtifactRef artifact = new CompletedArtifactRef(
                "file-output-unknown",
                "EXTRACTED_JSON",
                "application/json",
                128L,
                OUTPUT_CHECKSUM
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(artifact),
                FileParseStageCompletionArtifacts.aggregateOutputDigest(List.of(artifact)),
                Map.of(),
                Map.of()
        ));

        assertThatThrownBy(() -> handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prepared output upload");

        verifyNoInteractions(internalArtifacts);
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
    }

    @Test
    void lateCallbackForCancelledReceiptDoesNotFinalizeOrMutateReceipt() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(cancelledReceipt());
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(completedArtifact()),
                OUTPUT_DIGEST,
                Map.of("artifactCount", 1),
                Map.of()
        ));

        assertThatThrownBy(() -> handler.handle(
                waitingJob(),
                new AsyncJobWritebackCommand(context(), completionPayload, "sha256:writeback", NOW)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not accept callback: CANCELLED");

        verifyNoInteractions(internalArtifacts);
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.CANCELLED);
        assertThat(receipts.current.outputDigest()).isNull();
    }

    private static AsyncJob waitingJob() {
        return AsyncJob.rehydrate(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                AsyncJobRequester.system(),
                FileParseRequestSubmissionService.JOB_TYPE,
                "FILE_PARSE_REQUEST",
                REQUEST_ID.toString(),
                Map.of("requestId", REQUEST_ID.toString()),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                NOW.plus(Duration.ofMinutes(10)),
                "trace-1",
                NOW.minusSeconds(10),
                List.of(),
                AsyncJobStatus.WAITING_CALLBACK,
                1,
                0,
                "waiting for callback",
                Map.of(),
                null,
                NOW,
                NOW.minusSeconds(1),
                null,
                NOW.minusSeconds(1),
                0
        );
    }

    private static FileParseStageReceiptSnapshot waitingReceiptWithOutputUpload() {
        return waitingReceiptWithOutputUpload(true);
    }

    private static FileParseStageReceiptSnapshot waitingReceiptWithOutputUpload(boolean required) {
        return withRuntimeContext(new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.EXTRACT,
                3,
                "document.extract",
                "v1",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.WAITING_CALLBACK,
                INPUT_DIGEST,
                null,
                Map.of("INPUT", Map.of("fileCode", "file-input-1")),
                Map.of("EXTRACTED_JSON", Map.of(
                        "fileCode", "file-output-1",
                        "artifactRole", "EXTRACTED_JSON",
                        "allowedContentTypes", List.of("application/json"),
                        "maximumBytes", 1_048_576L,
                        "required", required
                )),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                NOW.minusSeconds(1),
                null,
                0
        , 0L, null, null, null, Map.of(), null));
    }

    private static FileParseStageReceiptSnapshot waitingReceiptWithTwoOutputUploads() {
        return withRuntimeContext(new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.EXTRACT,
                3,
                "document.extract",
                "v1",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.WAITING_CALLBACK,
                INPUT_DIGEST,
                null,
                Map.of("INPUT", Map.of("fileCode", "file-input-1")),
                Map.of(
                        "EXTRACTED_JSON", Map.of(
                                "fileCode", "file-output-1",
                                "artifactRole", "EXTRACTED_JSON",
                                "allowedContentTypes", List.of("application/json"),
                                "maximumBytes", 1_048_576L
                        ),
                        "AI_RAW", Map.of(
                                "fileCode", "file-ai-raw",
                                "artifactRole", "AI_RAW",
                                "allowedContentTypes", List.of("application/json"),
                                "maximumBytes", 1_048_576L
                        )
                ),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                NOW.minusSeconds(1),
                null,
                0
        , 0L, null, null, null, Map.of(), null));
    }

    private static FileParseStageReceiptSnapshot succeededReceipt(String outputDigest) {
        return withRuntimeContext(new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.EXTRACT,
                3,
                "document.extract",
                "v1",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.SUCCEEDED,
                INPUT_DIGEST,
                outputDigest,
                Map.of("INPUT", Map.of("fileCode", "file-input-1")),
                Map.of("file-output-1", Map.of(
                        "fileCode", "file-output-1",
                        "artifactRole", "EXTRACTED_JSON",
                        "contentType", "application/json",
                        "sizeBytes", 128L,
                        "checksumSha256", OUTPUT_CHECKSUM,
                        "safeFilename", "internal-file-output-1.json"
                )),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                NOW.minusSeconds(1),
                NOW,
                1
        , 0L, null, null, null, Map.of(), null));
    }

    private static FileParseStageReceiptSnapshot cancelledReceipt() {
        return withRuntimeContext(new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.EXTRACT,
                3,
                "document.extract",
                "v1",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.CANCELLED,
                INPUT_DIGEST,
                null,
                Map.of("INPUT", Map.of("fileCode", "file-input-1")),
                Map.of("EXTRACTED_JSON", Map.of(
                        "fileCode", "file-output-1",
                        "artifactRole", "EXTRACTED_JSON",
                        "allowedContentTypes", List.of("application/json"),
                        "maximumBytes", 1_048_576L
                )),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                NOW.minusSeconds(1),
                NOW,
                1
        , 0L, null, null, null, Map.of(), null));
    }

    private static CompletedArtifactRef completedArtifact() {
        return new CompletedArtifactRef(
                "file-output-1",
                "EXTRACTED_JSON",
                "application/json",
                128L,
                OUTPUT_CHECKSUM
        );
    }

    private static AsyncJobWritebackContext context() {
        return new AsyncJobWritebackContext(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                1,
                "fp-5001",
                Set.of(AsyncJobWritebackOperation.RESULT),
                NOW.minusSeconds(30),
                NOW.plus(Duration.ofMinutes(10)),
                "kid-1"
        );
    }

    private static FileParseStageReceiptSnapshot waitingReceipt() {
        return withRuntimeContext(new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.EXTRACT,
                3,
                "document.extract",
                "v1",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.WAITING_CALLBACK,
                INPUT_DIGEST,
                null,
                Map.of("INPUT", Map.of("fileCode", "file-input-1")),
                Map.of("EXTRACTED_JSON", Map.of("fileCode", "file-output-1")),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                NOW.minusSeconds(1),
                null,
                0
        , 0L, null, null, null, Map.of(), null));
    }

    private static FileParseStageReceiptSnapshot withRuntimeContext(FileParseStageReceiptSnapshot receipt) {
        return new FileParseStageReceiptSnapshot(
                receipt.receiptId(), receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(),
                receipt.asyncJobId(), receipt.stageCode(), receipt.stageOrder(), receipt.processorCode(),
                receipt.processorVersion(), receipt.stageAttempt(), receipt.jobAttempt(),
                receipt.stageIdempotencyKey(), receipt.executionTarget(), receipt.invocationCode(), receipt.status(),
                receipt.inputDigest(), receipt.outputDigest(), receipt.inputArtifactRefs(), receipt.outputArtifactRefs(),
                receipt.safeMetrics(), receipt.errorCode(), receipt.retryable(), receipt.callbackDeadline(),
                receipt.createdAt(), receipt.dispatchedAt(), receipt.completedAt(), receipt.versionNo(), 2L,
                null, null, null, Map.of("profileVersionId", "201"), null
        );
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
    }

    private static void assertNoRemoteFailureMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("secret");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("/var/private");
        assertThat(serialized).doesNotContain("input.pdf");
    }

    private static final class InMemoryReceiptRepository extends io.saasforge.fileparsing.StageOutputMemory {

        private FileParseStageReceiptSnapshot current;

        private InMemoryReceiptRepository(FileParseStageReceiptSnapshot current) {
            this.current = current;
        }

        @Override
        public void save(FileParseStageReceiptSnapshot receipt) {
            this.current = receipt;
        }

        @Override
        public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
            return List.of();
        }

        @Override
        public Optional<FileParseStageReceiptSnapshot> findByInvocationCodeForUpdate(
                Long tenantId,
                String invocationCode
        ) {
            return current.tenantId().equals(tenantId) && current.invocationCode().equals(invocationCode)
                    ? Optional.of(current)
                    : Optional.empty();
        }

        @Override
        public boolean transitionWaitingCallback(
                Long tenantId,
                Long receiptId,
                long expectedVersionNo,
                FileParseStageReceiptStatus nextStatus,
                String outputDigest,
                Map<String, Object> outputArtifactRefs,
                Map<String, Object> safeMetrics,
                String errorCode,
                boolean retryable,
                Instant completedAt
        ) {
            if (!current.tenantId().equals(tenantId)
                    || !current.receiptId().equals(receiptId)
                    || current.versionNo() != expectedVersionNo
                    || current.status() != FileParseStageReceiptStatus.WAITING_CALLBACK) {
                return false;
            }
            current = new FileParseStageReceiptSnapshot(
                    current.receiptId(),
                    current.tenantId(),
                    current.sourceAppId(),
                    current.requestId(),
                    current.asyncJobId(),
                    current.stageCode(),
                    current.stageOrder(),
                    current.processorCode(),
                    current.processorVersion(),
                    current.stageAttempt(),
                    current.jobAttempt(),
                    current.stageIdempotencyKey(),
                    current.executionTarget(),
                    current.invocationCode(),
                    nextStatus,
                    current.inputDigest(),
                    outputDigest,
                    current.inputArtifactRefs(),
                    outputArtifactRefs,
                    safeMetrics,
                    errorCode,
                    retryable,
                    current.callbackDeadline(),
                    current.createdAt(),
                    current.dispatchedAt(),
                    completedAt,
                    current.versionNo() + 1
            , 0L, null, null, null, Map.of(), null);
            return true;
        }
    }
}
