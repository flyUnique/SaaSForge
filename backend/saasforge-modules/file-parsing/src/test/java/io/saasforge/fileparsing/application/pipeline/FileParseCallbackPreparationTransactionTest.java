package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.AsyncJobSnapshots;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobWaitingCallbackPreparationService;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.CreateInternalFileUploadCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadResult;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseWaitingCallbackPreparationHook;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseCallbackPreparationTransactionTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);
    private static final String INPUT_CHECKSUM = "2".repeat(64);

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void handlerOnlyReturnsPreparationAndCoordinatorCreatesReceiptUploadAndWaitingState() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.createUpload(org.mockito.ArgumentMatchers.any(CreateInternalFileUploadCommand.class)))
                .thenReturn(new InternalFileUploadResult(
                        "file-output-1",
                        NOW.plus(Duration.ofMinutes(10)),
                        1_048_576L
                ));
        AsyncJob job = runningJob();
        AsyncJobRepository jobs = new DirectJobRepository(job);
        FileParsePipelineOrchestrator orchestrator = mock(FileParsePipelineOrchestrator.class);
        when(orchestrator.run(job)).thenThrow(new FileParseRemoteStageAwaitingCallback(
                "waiting for file parse EXTRACT callback",
                resultPayload(),
                new AsyncJobWaitingCallbackPreparation("file_parse_stage", preparationPayload())
        ));

        AsyncJobResult handlerResult = new FileParseAsyncJobHandler(orchestrator).handle(job);

        assertThat(handlerResult.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_CALLBACK);
        assertThat(receipts.saved).isEmpty();
        verifyNoInteractions(internalArtifacts);

        AsyncJob prepared = coordinator(jobs, receipts, internalArtifacts).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                handlerResult,
                List.of(AsyncJobStep.succeeded("handler.extract", Map.of("stageCode", "EXTRACT")))
        );

        assertThat(prepared.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(prepared.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("handler.extract", "prepare-cloud-function-1-extract");
        assertThat(prepared.resultPayload()).containsEntry("stageCode", "EXTRACT");
        assertThat(receipts.saved).hasSize(1);
        FileParseStageReceiptSnapshot receipt = receipts.saved.getFirst();
        assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.DISPATCH_PENDING);
        assertThat(receipt.invocationCode()).isEqualTo("fp-5001");
        assertThat(receipt.safeMetrics().get("safeParameters"))
                .isEqualTo(preparationPayload().get("safeParameters"));
        assertNoAuthorizationMaterial(prepared.resultPayload());
        assertNoAuthorizationMaterial(receipt.inputArtifactRefs());
        assertNoAuthorizationMaterial(receipt.outputArtifactRefs());
        assertNoAuthorizationMaterial(receipt.safeMetrics());
    }

    @Test
    void ownerRejectsMalformedReferencesRolesDigestsAndPlanBeforeReservingUploads() {
        var receipts = new InMemoryReceiptRepository();
        var internal = mock(InternalArtifactApplicationService.class);
        var jobs = new DirectJobRepository(runningJob());
        var coordinator = coordinator(jobs, receipts, internal);
        String signed = "https://fixture.invalid/object?X-Amz-Signature=fixture";
        Map<Object, Object> badFile = new LinkedHashMap<>((Map<?, ?>) preparationPayload().get("file"));
        badFile.put("fileCode", signed);
        for (var change : List.<Map<String, Object>>of(Map.of("files", List.of(signed)), Map.of("files", List.of(badFile)),
                Map.of("outputArtifactRoles", List.of(signed)), Map.of("upstreamInputDigest", signed),
                Map.of("safeParameters", Map.of("nested", Map.of("endpointHint", signed))))) {
            var preparation = new LinkedHashMap<>(preparationPayload());
            preparation.putAll(change);
            assertThatThrownBy(() -> coordinator.prepare(TENANT_ID, JOB_ID, 1,
                    AsyncJobResult.waitingForPreparedCallback("waiting", resultPayload(),
                            new AsyncJobWaitingCallbackPreparation("file_parse_stage", preparation)), List.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(receipts.saved).isEmpty();
        verifyNoInteractions(internal);
    }

    private TransactionalAsyncJobWaitingCallbackPreparationService coordinator(
            AsyncJobRepository jobs,
            FileParseStageReceiptRepository receipts,
            InternalArtifactApplicationService internalArtifacts
    ) {
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                new FileParseRemoteStagePreparationService(
                        receipts,
                        internalArtifacts,
                        new AtomicLong(5001)::getAndIncrement,
                        () -> (sourceJob, receipt) -> { }
                )
        );
        return new TransactionalAsyncJobWaitingCallbackPreparationService(
                jobs,
                new AsyncJobWaitingCallbackPreparationRegistry(List.of(hook)),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop()),
                clock,
                transactionTemplate()
        );
    }

    private static AsyncJob runningJob() {
        AsyncJob job = AsyncJob.create(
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
        job.markRunning(NOW.minusSeconds(1));
        return job;
    }

    private static Map<String, Object> resultPayload() {
        return Map.of(
                "requestId", REQUEST_ID.toString(),
                "stageCode", "EXTRACT",
                "stageAttempt", 1,
                "inputDigest", INPUT_DIGEST,
                "deadlineAt", NOW.plus(Duration.ofMinutes(5)).toString()
        );
    }

    private static Map<String, Object> preparationPayload() {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("fileCode", "file-input-1");
        file.put("artifactRole", "INPUT");
        file.put("safeFilename", "input.pdf");
        file.put("contentType", "application/pdf");
        file.put("sizeBytes", 4096L);
        file.put("checksumSha256", INPUT_CHECKSUM);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", REQUEST_ID.toString());
        payload.put("profileVersionId", "201");
        payload.put("requestVersion", 1L);
        payload.put("stageCode", "EXTRACT");
        payload.put("stageOrder", 3);
        payload.put("stageAttempt", 1);
        payload.put("inputDigest", INPUT_DIGEST);
        payload.put("deadlineAt", NOW.plus(Duration.ofMinutes(5)).toString());
        payload.put("processorCode", "document.extract");
        payload.put("processorVersion", "v1");
        payload.put("file", file);
        payload.put("safeParameters", Map.of(
                "contractVersion", "file-parse-stage/v3",
                "functionCode", "file-parse.document-extract-v1",
                "invocationMode", "ASYNC",
                "maximumPages", 20,
                "maximumArtifacts", 64,
                "timeoutSeconds", 300
        ));
        return Map.copyOf(payload);
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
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

        private final List<FileParseStageReceiptSnapshot> saved = new ArrayList<>();

        @Override
        public void save(FileParseStageReceiptSnapshot receipt) {
            saved.add(receipt);
        }

        @Override
        public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
            return List.of();
        }

        @Override
        public List<FileParseStageReceiptSnapshot> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream().filter(receipt -> receipt.tenantId().equals(tenantId))
                    .filter(receipt -> receipt.sourceAppId().equals(sourceAppId))
                    .filter(receipt -> receipt.requestId().equals(requestId)).toList();
        }

        @Override
        public Optional<FileParseStageReceiptSnapshot> findByStageAttempt(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                io.saasforge.fileparsing.core.stage.FileParseStageCode stageCode,
                int stageAttempt
        ) {
            return saved.stream()
                    .filter(receipt -> receipt.tenantId().equals(tenantId))
                    .filter(receipt -> receipt.sourceAppId().equals(sourceAppId))
                    .filter(receipt -> receipt.requestId().equals(requestId))
                    .filter(receipt -> receipt.stageCode() == stageCode)
                    .filter(receipt -> receipt.stageAttempt() == stageAttempt)
                    .findFirst();
        }
    }
}
