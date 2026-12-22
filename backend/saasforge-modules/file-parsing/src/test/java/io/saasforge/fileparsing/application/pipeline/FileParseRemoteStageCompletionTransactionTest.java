package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.AsyncJobSnapshots;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobResultWritebackService;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.file.application.FinalizeInternalArtifactCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.fileparsing.adapter.asynctask.FileParseStageResultWritebackHandler;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseRemoteStageCompletionTransactionTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);
    private static final String OUTPUT_CHECKSUM = "3".repeat(64);
    private static final String OUTPUT_DIGEST =
            "sha256:8f7fa43840282eb79620c982537413fd292a1beaef9d35808c2f6b4f9a4beafc";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void successfulCallbackFinalizesReceiptWritesEvidenceContinuesAndTriggersSameJobAfterCommit() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload(Map.of(), false));
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        DirectJobRepository jobs = new DirectJobRepository(waitingJob());
        RecordingTrigger trigger = new RecordingTrigger();
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        TransactionalAsyncJobResultWritebackService service = writebackService(
                jobs,
                receipts,
                internalArtifacts,
                codec,
                trigger
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(),
                OUTPUT_DIGEST,
                Map.of("artifactCount", 0, "candidate", Map.of("privateField", "sensitive-value")),
                Map.of("durationMs", 1200)
        ));

        AsyncJob updated = service.writeResult(new AsyncJobWritebackCommand(
                context(),
                completionPayload,
                "sha256:writeback",
                NOW
        ));

        assertThat(updated).isNotSameAs(jobs.job);
        assertThat(updated.versionNo()).isEqualTo(jobs.job.versionNo());
        assertThat(updated.status()).isEqualTo(jobs.job.status());
        assertThat(updated.resultPayload()).isEqualTo(jobs.job.resultPayload());
        assertThat(updated.resultPayload().toString()).doesNotContain("privateField", "sensitive-value");
        assertThat(updated.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(updated.nextRunAt()).isEqualTo(NOW);
        assertThat(updated.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("prepare-cloud-function-1-extract", "cloud-function-1-extract");
        assertThat(updated.steps().get(1).resultPayload())
                .containsEntry("receiptId", "5001")
                .containsEntry("invocationCode", "fp-5001")
                .containsEntry("stageCode", "EXTRACT")
                .containsEntry("status", FileParseStageOutcome.SUCCEEDED.name())
                .containsEntry("outputDigest", OUTPUT_DIGEST)
                .containsEntry("artifactCount", 0)
                .containsEntry("writebackDigest", "sha256:writeback")
                .containsEntry("writtenBackAt", NOW);
        assertNoAuthorizationMaterial(updated.steps().get(1).resultPayload());

        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
        assertThat(receipts.current.outputDigest()).isEqualTo(OUTPUT_DIGEST.substring("sha256:".length()));
        assertThat(receipts.current.safeMetrics()).containsEntry("durationMs", 1200);
        assertThat(receipts.current.outputArtifactRefs()).isEmpty();
        assertThat(trigger.triggeredJobs).containsExactly(updated);
        verifyNoInteractions(internalArtifacts);
    }

    @ParameterizedTest
    @CsvSource({"7,12", "8,11"})
    void callbackOutsideAppOrTenantCannotFinalizeArtifactsOrAdvancePipeline(Long tenantId, Long sourceAppId) {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload());
        InternalArtifactApplicationService artifacts = mock(InternalArtifactApplicationService.class);
        DirectJobRepository jobs = new DirectJobRepository(waitingJob());
        RecordingTrigger trigger = new RecordingTrigger();
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        TransactionalAsyncJobResultWritebackService service = writebackService(jobs, receipts, artifacts, codec, trigger);
        Map<String, Object> payload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001", REQUEST_ID, FileParseStageCode.EXTRACT, 1,
                List.of(completedArtifact()), OUTPUT_DIGEST, Map.of(), Map.of()));

        assertThatThrownBy(() -> service.writeResult(new AsyncJobWritebackCommand(
                context(tenantId, sourceAppId), payload, "sha256:wrong-scope", NOW)))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.GONE));

        assertThat(jobs.job.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
        assertThat(trigger.triggeredJobs).isEmpty();
        verify(artifacts, never()).finalizeUpload(any(FinalizeInternalArtifactCommand.class));
    }

    @Test
    void waitingConfirmationCallbackCreatesCheckpointMarksRequestWaitingAndPausesSameJob() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload(Map.of(
                "safeParameters", Map.of(
                        "checkpointTypes", List.of("MANUAL_CONTINUE"),
                        "checkpointRejectionStatus", "FAILED"
                )
        )));
        InMemoryRequestRepository requests = new InMemoryRequestRepository(FileParseRequest.rehydrate(
                REQUEST_ID,
                FileParseRequestStatus.WAITING_CALLBACK,
                FileParseStageCode.EXTRACT,
                null,
                2
        ));
        InMemoryCheckpointRepository checkpoints = new InMemoryCheckpointRepository();
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        DirectJobRepository jobs = new DirectJobRepository(waitingJob());
        RecordingTrigger trigger = new RecordingTrigger();
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        TransactionalAsyncJobResultWritebackService service = writebackService(
                jobs,
                receipts,
                internalArtifacts,
                codec,
                trigger,
                requests,
                checkpoints,
                () -> 7001L
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.waitingConfirmation(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(),
                OUTPUT_DIGEST,
                Map.of(
                        "checkpointType", "MANUAL_CONTINUE",
                        "reasonCode", "LOW_CONFIDENCE_GROUPING"
                ),
                Map.of("durationMs", 1200)
        ));

        AsyncJob updated = service.writeResult(new AsyncJobWritebackCommand(
                context(),
                completionPayload,
                "sha256:writeback",
                NOW
        ));

        assertThat(updated.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(updated.resultPayload())
                .containsEntry("checkpointId", "7001")
                .containsEntry("checkpointType", "MANUAL_CONTINUE")
                .containsEntry("status", FileParseStageOutcome.WAITING_CONFIRMATION.name());
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CONFIRMATION);
        assertThat(receipts.current.outputArtifactRefs())
                .containsEntry("checkpointId", "7001");
        assertThat(requests.status).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(requests.currentStageCode).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(requests.activeCheckpointId).isEqualTo(7001L);
        assertThat(checkpoints.saved).singleElement().satisfies(checkpoint -> {
            assertThat(checkpoint.checkpointId()).isEqualTo(7001L);
            assertThat(checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
            assertThat(checkpoint.checkpointType()).isEqualTo(FileParseCheckpointType.MANUAL_CONTINUE);
            assertThat(checkpoint.resolvedAt()).isNull();
            assertThat(checkpoint.checkpointPayload().path("safePayload").path("reasonCode").asText())
                    .isEqualTo("LOW_CONFIDENCE_GROUPING");
            assertThat(checkpoint.safeSummary()).containsEntry("checkpointRejectionStatus", "FAILED");
        });
        assertThat(trigger.triggeredJobs).isEmpty();
    }

    @Test
    void waitingConfirmationCallbackRejectsCheckpointTypeOutsideReceiptPolicy() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload(Map.of(
                "safeParameters", Map.of("checkpointTypes", List.of("GROUP_CONFIRMATION"))
        )));
        InMemoryRequestRepository requests = new InMemoryRequestRepository(FileParseRequest.rehydrate(
                REQUEST_ID,
                FileParseRequestStatus.WAITING_CALLBACK,
                FileParseStageCode.EXTRACT,
                null,
                2
        ));
        InMemoryCheckpointRepository checkpoints = new InMemoryCheckpointRepository();
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        DirectJobRepository jobs = new DirectJobRepository(waitingJob());
        RecordingTrigger trigger = new RecordingTrigger();
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        TransactionalAsyncJobResultWritebackService service = writebackService(
                jobs,
                receipts,
                internalArtifacts,
                codec,
                trigger,
                requests,
                checkpoints,
                () -> 7001L
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.waitingConfirmation(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(),
                OUTPUT_DIGEST,
                Map.of("checkpointType", "MANUAL_CONTINUE"),
                Map.of("durationMs", 1200)
        ));

        assertThatThrownBy(() -> service.writeResult(new AsyncJobWritebackCommand(
                context(),
                completionPayload,
                "sha256:writeback",
                NOW
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("checkpoint type MANUAL_CONTINUE is not allowed");
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
        assertThat(checkpoints.saved).isEmpty();
        assertThat(jobs.job.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(trigger.triggeredJobs).isEmpty();
        verify(internalArtifacts, never()).finalizeUpload(any(FinalizeInternalArtifactCommand.class));
    }

    @Test
    void staleGenerationCallbackCannotOverwriteNewRequestGeneration() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(waitingReceiptWithOutputUpload());
        InMemoryRequestRepository requests = new InMemoryRequestRepository(FileParseRequest.rehydrate(
                REQUEST_ID,
                FileParseRequestStatus.WAITING_CALLBACK,
                FileParseStageCode.EXTRACT,
                null,
                3
        ));
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        DirectJobRepository jobs = new DirectJobRepository(waitingJob());
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        TransactionalAsyncJobResultWritebackService service = writebackService(
                jobs,
                receipts,
                internalArtifacts,
                codec,
                new RecordingTrigger(),
                requests,
                new InMemoryCheckpointRepository(),
                () -> 7001L
        );
        Map<String, Object> completionPayload = codec.encodeCompletion(StageCompletion.succeeded(
                "fp-5001",
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                1,
                List.of(),
                OUTPUT_DIGEST,
                Map.of("candidate", Map.of("privateField", "stale")),
                Map.of("durationMs", 1200)
        ));

        assertThatThrownBy(() -> service.writeResult(new AsyncJobWritebackCommand(
                context(), completionPayload, "sha256:stale", NOW)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("callback generation is stale");
        assertThat(receipts.current.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
        assertThat(receipts.findStageOutput(TENANT_ID, SOURCE_APP_ID, 5001L)).isEmpty();
        verify(internalArtifacts, never()).finalizeUpload(any(FinalizeInternalArtifactCommand.class));
    }

    private TransactionalAsyncJobResultWritebackService writebackService(
            AsyncJobRepository jobs,
            FileParseStageReceiptRepository receipts,
            InternalArtifactApplicationService internalArtifacts,
            FileParseStageEnvelopeCodec codec,
            AsyncJobTrigger trigger
    ) {
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        clock,
                        null,
                        null,
                        null,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                AsyncHookDispatcher.noop()
        );
        return new TransactionalAsyncJobResultWritebackService(
                new AsyncJobResultWritebackProcessor(jobs, List.of(handler), transitionService),
                new AsyncJobProgressService(jobs, clock),
                clock,
                transactionTemplate(),
                trigger
        );
    }

    private TransactionalAsyncJobResultWritebackService writebackService(
            AsyncJobRepository jobs,
            FileParseStageReceiptRepository receipts,
            InternalArtifactApplicationService internalArtifacts,
            FileParseStageEnvelopeCodec codec,
            AsyncJobTrigger trigger,
            FileParseRequestRepository requests,
            FileParseCheckpointRepository checkpoints,
            Supplier<Long> idSupplier
    ) {
        FileParseStageResultWritebackHandler handler = new FileParseStageResultWritebackHandler(
                new FileParseRemoteStageCompletionService(receipts,
                        new FileParseRemoteArtifactFinalizer(internalArtifacts),
                        clock,
                        requests,
                        checkpoints,
                        idSupplier,
                        new tools.jackson.databind.json.JsonMapper(),
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()),
                        new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()),
                codec
        );
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                AsyncHookDispatcher.noop()
        );
        return new TransactionalAsyncJobResultWritebackService(
                new AsyncJobResultWritebackProcessor(jobs, List.of(handler), transitionService),
                new AsyncJobProgressService(jobs, clock),
                clock,
                transactionTemplate(),
                trigger
        );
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
                Map.of(
                        "requestId", REQUEST_ID.toString(),
                        "inputFileCode", "file-input-1",
                        "inputDigest", INPUT_DIGEST
                ),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                NOW.plus(Duration.ofMinutes(10)),
                "trace-1",
                NOW.minusSeconds(10),
                List.of(AsyncJobStep.succeeded(
                        "prepare-cloud-function-1-extract",
                        Map.of(
                                "stageCode", "EXTRACT",
                                "stageAttempt", 1,
                                "invocationCode", "fp-5001"
                        )
                )),
                AsyncJobStatus.WAITING_CALLBACK,
                1,
                0,
                "waiting for callback",
                Map.of("stageCode", "EXTRACT"),
                null,
                NOW,
                NOW.minusSeconds(1),
                null,
                NOW.minusSeconds(1),
                0
        );
    }

    private static AsyncJobWritebackContext context() {
        return context(TENANT_ID, SOURCE_APP_ID);
    }

    private static AsyncJobWritebackContext context(Long tenantId, Long sourceAppId) {
        return new AsyncJobWritebackContext(
                tenantId,
                sourceAppId,
                JOB_ID,
                1,
                "fp-5001",
                Set.of(AsyncJobWritebackOperation.RESULT),
                NOW.minusSeconds(30),
                NOW.plus(Duration.ofMinutes(10)),
                "kid-1"
        );
    }

    private static FileParseStageReceiptSnapshot waitingReceiptWithOutputUpload() {
        return waitingReceiptWithOutputUpload(Map.of());
    }

    private static FileParseStageReceiptSnapshot waitingReceiptWithOutputUpload(Map<String, Object> safeMetrics) {
        return waitingReceiptWithOutputUpload(safeMetrics, true);
    }

    private static FileParseStageReceiptSnapshot waitingReceiptWithOutputUpload(Map<String, Object> safeMetrics, boolean required) {
        return new FileParseStageReceiptSnapshot(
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
                safeMetrics,
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                NOW.minusSeconds(1),
                null,
                0,
                2,
                null,
                null,
                null,
                Map.of("profileVersionId", "101"),
                null
        );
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

    private static TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
            }
        });
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
    }

    private static final class DirectJobRepository implements AsyncJobRepository {

        private AsyncJob job;

        private DirectJobRepository(AsyncJob job) {
            this.job = AsyncJobSnapshots.snapshot(job);
        }

        @Override
        public void insert(AsyncJob job) {
            this.job = AsyncJobSnapshots.snapshot(job);
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            if (this.job == null || !this.job.jobId().equals(job.jobId())
                    || !java.util.Objects.equals(this.job.tenantId(), job.tenantId())
                    || !java.util.Objects.equals(this.job.sourceAppId(), job.sourceAppId())
                    || this.job.versionNo() != expectedVersionNo) return false;
            this.job = AsyncJobSnapshots.snapshot(job);
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return this.job.jobId().equals(jobId) ? Optional.of(AsyncJobSnapshots.snapshot(this.job)) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return this.job.tenantId().equals(tenantId) && this.job.jobId().equals(jobId)
                    ? Optional.of(AsyncJobSnapshots.snapshot(this.job))
                    : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findById(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> sourceAppId != null && sourceAppId.equals(job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new AssertionError("Unused async capability: page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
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
                    current.versionNo() + 1,
                    current.requestGeneration(),
                    findStageOutput(current.tenantId(), current.sourceAppId(), current.receiptId())
                            .map(io.saasforge.fileparsing.port.FileParseStageOutput::payload).orElse(null),
                    findStageOutput(current.tenantId(), current.sourceAppId(), current.receiptId())
                            .map(io.saasforge.fileparsing.port.FileParseStageOutput::payloadDigest).orElse(null),
                    findStageOutput(current.tenantId(), current.sourceAppId(), current.receiptId())
                            .map(io.saasforge.fileparsing.port.FileParseStageOutput::schemaVersion).orElse(null),
                    findStageOutput(current.tenantId(), current.sourceAppId(), current.receiptId())
                            .map(io.saasforge.fileparsing.port.FileParseStageOutput::safeContext).orElse(Map.of()),
                    null
            );
            return true;
        }
    }

    private static final class InMemoryRequestRepository implements FileParseRequestRepository {

        private final Long requestId;
        private FileParseRequestStatus status;
        private FileParseStageCode currentStageCode;
        private Long activeCheckpointId;
        private long versionNo;

        private InMemoryRequestRepository(FileParseRequest request) {
            this.requestId = request.requestId();
            this.status = request.status();
            this.currentStageCode = request.currentStageCode();
            this.activeCheckpointId = request.activeCheckpointId();
            this.versionNo = request.versionNo();
        }

        @Override
        public void save(io.saasforge.fileparsing.port.FileParseRequestSnapshot request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<FileParseRequest> findById(Long tenantId, Long sourceAppId, Long requestId) {
            return findByIdForUpdate(tenantId, sourceAppId, requestId);
        }

        @Override
        public Optional<FileParseRequest> findByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            if (!TENANT_ID.equals(tenantId) || !SOURCE_APP_ID.equals(sourceAppId) || !this.requestId.equals(requestId)) {
                return Optional.empty();
            }
            return Optional.of(FileParseRequest.rehydrate(
                    requestId,
                    status,
                    currentStageCode,
                    activeCheckpointId,
                    versionNo
            ));
        }

        @Override
        public Optional<FileParseRequest> findByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public boolean compareAndSetStatus(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                Instant now
        ) {
            return compareAndSetState(tenantId, sourceAppId, requestId, expectedVersionNo, nextStatus, null, null, now);
        }

        @Override
        public boolean compareAndSetState(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                FileParseStageCode currentStageCode,
                Long activeCheckpointId,
                Instant now
        ) {
            if (!TENANT_ID.equals(tenantId)
                    || !SOURCE_APP_ID.equals(sourceAppId)
                    || !this.requestId.equals(requestId)
                    || versionNo != expectedVersionNo) {
                return false;
            }
            this.status = nextStatus;
            this.currentStageCode = currentStageCode;
            this.activeCheckpointId = activeCheckpointId;
            this.versionNo++;
            return true;
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope, java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findStatusSnapshots");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findSnapshotById");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findSnapshotByIdForUpdate");
        }

        @Override
        public boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: markDetailStatusRevealed");
        }

        @Override
        public boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: resetForRetry");
        }

        @Override
        public boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetStatus");
        }

        @Override
        public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            io.saasforge.fileparsing.core.stage.FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetState");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }
}

    private static final class InMemoryCheckpointRepository implements FileParseCheckpointRepository {

        private final List<FileParseCheckpoint> saved = new ArrayList<>();

        @Override
        public void save(FileParseCheckpoint checkpoint) {
            saved.add(checkpoint);
        }

        @Override
        public Optional<FileParseCheckpoint> findOpen(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(checkpoint -> checkpoint.tenantId().equals(tenantId))
                    .filter(checkpoint -> checkpoint.sourceAppId().equals(sourceAppId))
                    .filter(checkpoint -> checkpoint.requestId().equals(requestId))
                    .filter(checkpoint -> checkpoint.state() == FileParseCheckpointState.OPEN)
                    .findFirst();
        }

        @Override
        public boolean compareAndResolveCheckpoint(
                Long tenantId,
                Long sourceAppId,
                Long checkpointId,
                long versionNo,
                FileParseCheckpointState nextState,
                String actorType,
                Long actorId,
                Instant resolvedAt,
                Map<String, Object> safeSummary
        ) {
            return false;
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCheckpoint> findLatestByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findLatestByRequestId");
        }

        @Override
        public Optional<FileParseCheckpoint> findLatestByType(
                Long tenantId, Long sourceAppId, Long requestId, FileParseCheckpointType checkpointType
        ) {
            throw new AssertionError("Unused repository capability: findLatestByType");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseCheckpoint> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findLatestByRequestIds");
        }

        @Override
        public boolean compareAndResolveSystemCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            io.saasforge.fileparsing.core.workspace.FileParseCheckpointState nextState,
            String executionRef,
            java.time.Instant resolvedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            throw new AssertionError("Unused repository capability: compareAndResolveSystemCheckpoint");
        }
}

    private static final class RecordingTrigger implements AsyncJobTrigger {

        private final List<AsyncJob> triggeredJobs = new ArrayList<>();

        @Override
        public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
            return mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED;
        }

        @Override
        public void trigger(AsyncJob job) {
            triggeredJobs.add(job);
        }
    }
}
