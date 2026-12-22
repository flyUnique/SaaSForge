package io.saasforge.asynctask.adapter.transaction;

import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionalAsyncJobWaitingCallbackPreparationServiceTest {

    private static final Long TENANT_ID = 7L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void preparesCallbackWaitWithHandlerAndPreparationEvidence() {
        AsyncJobRepository repository = runningRepository();
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);
        TransactionalAsyncJobWaitingCallbackPreparationService service = service(
                repository,
                transactionTemplate(),
                hook
        );

        AsyncJob prepared = service.prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(),
                List.of(AsyncJobStep.succeeded("handler.stage", Map.of("stage", "EXTRACT")))
        );

        assertThat(prepared.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(prepared.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("handler.stage", "prepare.callback");
        assertThat(hook.prepareCalls).isEqualTo(1);
    }

    @Test
    void rejectsWrongAttemptAndNonRunningStateBeforeCallingHook() {
        AsyncJobRepository repository = runningRepository();
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);
        TransactionalAsyncJobWaitingCallbackPreparationService service = service(
                repository,
                transactionTemplate(),
                hook
        );

        assertThatThrownBy(() -> service.prepare(TENANT_ID, JOB_ID, 2, preparedWaitingResult(), List.of()))
                .isInstanceOf(IllegalStateException.class);
        AsyncJob pending = newJob();
        repository.updateIfVersionMatches(pending, repository.findById(pending.jobId()).orElseThrow().versionNo());
        assertThatThrownBy(() -> service.prepare(TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(hook.prepareCalls).isZero();
    }

    @Test
    void rejectsMissingOrElapsedTimeoutBeforeCallingHook() {
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        assertThatThrownBy(() -> service(runningRepositoryWithoutTimeout(), transactionTemplate(), hook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()
        )).isInstanceOf(IllegalStateException.class).hasMessageContaining("timeout");
        assertThatThrownBy(() -> service(runningRepository(Duration.ofSeconds(1)), transactionTemplate(), hook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()
        )).isInstanceOf(IllegalStateException.class).hasMessageContaining("timed out");

        assertThat(hook.prepareCalls).isZero();
    }

    @Test
    void rejectsUnknownPreparationPayloadStructuresBeforeCallingHook() {
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), hook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(Map.of("callback", Map.of(
                        "host", "callback.example.test",
                        "path", "/writeback",
                        "method", "POST",
                        "headers", Map.of("authorization", "Bearer hidden"),
                        "body", "hidden"
                ))),
                List.of()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unsafe");
        assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), hook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(Map.of("credential", "hidden")),
                List.of()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unsafe");

        assertThat(hook.prepareCalls).isZero();
    }

    @Test
    void genericPreparationDoesNotAcceptFileParseSpecificPayloadKeys() {
        String sensitive = "https://fixture.invalid/object?X-Amz-Signature=fixture";
        for (var value : List.<Map<String, Object>>of(Map.of("files", List.of(sensitive)),
                Map.of("outputArtifactRoles", List.of(sensitive)), Map.of("upstreamInputDigest", sensitive))) {
            ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);
            assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), hook).prepare(
                    TENANT_ID, JOB_ID, 1, preparedWaitingResult(value), List.of()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unsafe");
            assertThat(hook.prepareCalls).isZero();
        }
    }

    @Test
    void acceptsApprovedStagePreparationMetadata() {
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        AsyncJob prepared = service(runningRepository(), transactionTemplate(), hook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(Map.of(
                        "requestId", 1001L,
                        "stageCode", "EXTRACT",
                        "stageAttempt", 2,
                        "inputDigest", "sha256:input",
                        "deadline", "2026-08-23T12:05:00Z",
                        "file", Map.of(
                                "fileCode", "file-input-1",
                                "artifactRole", "INPUT",
                                "safeFilename", "input.pdf",
                                "contentType", "application/pdf",
                                "sizeBytes", 4096L,
                                "checksumSha256", "0".repeat(64)
                        ),
                        "grant", Map.of(
                                "grantCode", "grant-1",
                                "fileCode", "file-output-1",
                                "artifactRole", "EXTRACTED",
                                "contentType", "application/json",
                                "maximumBytes", 1_048_576L
                        ),
                        "safeParameters", Map.of(
                                "contractVersion", "file-parse-stage/v1",
                                "functionCode", "file-parse.document-extract-v1",
                                "invocationMode", "ASYNC",
                                "maximumPages", 20,
                                "maximumArtifacts", 64,
                                "timeoutSeconds", 300
                        ),
                        "allowedContentTypes", List.of("application/json")
                )),
                List.of()
        );

        assertThat(prepared.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(hook.prepareCalls).isEqualTo(1);
    }

    @Test
    void rejectsInvalidCodesOversizedPayloadAndUnsafePreparationEvidence() {
        ReceiptHook invalidEvidenceHook = new ReceiptHook(
                null,
                "prepare/callback",
                Map.of("receiptId", "receipt-1"),
                false
        );
        ReceiptHook unsafeEvidenceHook = new ReceiptHook(
                null,
                "prepare.callback",
                Map.of("callback", Map.of("headers", Map.of("authorization", "Bearer hidden"))),
                false
        );

        assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), invalidEvidenceHook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                AsyncJobResult.waitingForPreparedCallback(
                        "waiting for callback",
                        Map.of("stage", "EXTRACT"),
                        new AsyncJobWaitingCallbackPreparation("file parse", Map.of("stage", "EXTRACT"))
                ),
                List.of()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("preparationCode");
        assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), invalidEvidenceHook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("evidenceStepName");
        assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), unsafeEvidenceHook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unsafe");
        assertThatThrownBy(() -> service(runningRepository(), transactionTemplate(), invalidEvidenceHook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(Map.of("stage", "a".repeat(16 * 1024))),
                List.of()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("16384");
    }

    @Test
    void acceptsSameExistingEvidenceButRejectsConflictingEvidence() {
        AsyncJobRepository sameRepository = runningRepository();
        addEvidence(sameRepository, Map.of("receiptId", "receipt-1"));
        ReceiptHook sameHook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        assertThat(service(sameRepository, transactionTemplate(), sameHook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()
        ).steps()).filteredOn(step -> step.stepName().equals("prepare.callback")).hasSize(1);

        AsyncJobRepository conflictingRepository = runningRepository();
        addEvidence(conflictingRepository, Map.of("receiptId", "different"));

        assertThatThrownBy(() -> service(conflictingRepository, transactionTemplate(), sameHook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), List.of()
        )).isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicts");
    }

    @Test
    void observesCancellationUnderLockWithoutResolvingOrCallingHook() {
        AsyncJobRepository repository = runningRepository();
        AsyncJob cancelled = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        cancelled.requestCancellation(NOW.minusSeconds(1));
        repository.updateIfVersionMatches(cancelled, repository.findById(cancelled.jobId()).orElseThrow().versionNo());
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        AsyncJob result = service(repository, transactionTemplate(), hook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(),
                List.of(AsyncJobStep.succeeded("handler.stage", Map.of("stage", "EXTRACT")))
        );

        assertThat(result.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(result.steps()).extracting(AsyncJobStep::stepName).containsExactly("handler.stage");
        assertThat(hook.prepareCalls).isZero();
    }

    @Test
    void dispatchesCancelledLifecycleHookWhenCancellationIsObservedUnderPreparationLock() {
        AsyncJobRepository repository = runningRepository();
        AsyncJob cancelling = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        cancelling.requestCancellation(NOW.minusSeconds(1));
        repository.updateIfVersionMatches(cancelling, repository.findById(cancelling.jobId()).orElseThrow().versionNo());
        ReceiptHook hook = new ReceiptHook(null, "prepare.callback", Map.of("receiptId", "receipt-1"), false);
        RecordingCancellationHook lifecycleHook = new RecordingCancellationHook();

        AsyncJob result = service(repository, transactionTemplate(), hook, lifecycleHook).prepare(
                TENANT_ID,
                JOB_ID,
                1,
                preparedWaitingResult(),
                List.of(AsyncJobStep.succeeded("handler.stage", Map.of("stage", "EXTRACT")))
        );

        assertThat(result.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.prepareCalls).isZero();
        assertThat(lifecycleHook.events).containsExactly("CANCELLED:" + JOB_ID);
    }

    @Test
    void rollsBackReceiptWhenHookWritesThenThrows() {
        ReceiptDatabase database = new ReceiptDatabase();
        AsyncJobRepository repository = transactionalRepository(database);
        ReceiptHook hook = new ReceiptHook(database, "prepare.callback", Map.of("receiptId", "receipt-1"), true);

        assertThatThrownBy(() -> service(repository, database.transactionTemplate(), hook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), handlerSteps()
        )).isInstanceOf(IllegalStateException.class).hasMessage("hook failure");

        assertThat(hook.dispatcherSawReceiptDuringPrepare).isFalse();
        assertThat(database.dispatcherReceiptCount()).isZero();
        database.assertJobProjectionUnchanged();
        assertRepositoryJobUnchanged(repository);
    }

    @Test
    void rollsBackReceiptWhenEvidenceIsAddedButJobSaveFails() {
        ReceiptDatabase database = new ReceiptDatabase();
        ThrowingSaveRepository repository = new ThrowingSaveRepository(transactionalRepository(database));
        ReceiptHook hook = new ReceiptHook(database, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        assertThatThrownBy(() -> service(repository, database.transactionTemplate(), hook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), handlerSteps()
        )).isInstanceOf(IllegalStateException.class).hasMessage("job save failed");

        assertThat(hook.dispatcherSawReceiptDuringPrepare).isFalse();
        assertThat(database.dispatcherReceiptCount()).isZero();
        database.assertJobProjectionUnchanged();
        assertRepositoryJobUnchanged(repository);
    }

    @Test
    void rollsBackReceiptWhenTransactionIsMarkedRollbackOnlyAfterSave() {
        ReceiptDatabase database = new ReceiptDatabase();
        AsyncJobRepository repository = transactionalRepository(database);
        ReceiptHook hook = new ReceiptHook(database, "prepare.callback", Map.of("receiptId", "receipt-1"), false);

        service(repository, new RollbackOnlyTransactionTemplate(database.transactionManager()), hook).prepare(
                TENANT_ID, JOB_ID, 1, preparedWaitingResult(), handlerSteps()
        );

        assertThat(hook.dispatcherSawReceiptDuringPrepare).isFalse();
        assertThat(database.dispatcherReceiptCount()).isZero();
        database.assertJobProjectionUnchanged();
        assertRepositoryJobUnchanged(repository);
    }

    private TransactionalAsyncJobWaitingCallbackPreparationService service(
            AsyncJobRepository repository,
            TransactionTemplate transactionTemplate,
            AsyncJobWaitingCallbackPreparationHook hook
    ) {
        return service(repository, transactionTemplate, hook, null);
    }

    private TransactionalAsyncJobWaitingCallbackPreparationService service(
            AsyncJobRepository repository,
            TransactionTemplate transactionTemplate,
            AsyncJobWaitingCallbackPreparationHook hook,
            AsyncJobHook lifecycleHook
    ) {
        AsyncHookDispatcher dispatcher = lifecycleHook == null
                ? AsyncHookDispatcher.noop()
                : new AsyncHookDispatcher(List.of(lifecycleHook));
        return new TransactionalAsyncJobWaitingCallbackPreparationService(
                repository,
                new AsyncJobWaitingCallbackPreparationRegistry(List.of(hook)),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), dispatcher),
                clock,
                transactionTemplate
        );
    }

    private static TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) {
            }
        });
    }

    private static AsyncJobRepository runningRepository() {
        return runningRepository(Duration.ofMinutes(5));
    }

    private static AsyncJobRepository runningRepository(Duration timeout) {
        AsyncJob job = newJob(timeout);
        job.markRunning(NOW.minusSeconds(1));
        return new DirectJobRepository(job);
    }

    private static AsyncJobRepository runningRepositoryWithoutTimeout() {
        AsyncJob job = newJob(null);
        job.markRunning(NOW.minusSeconds(1));
        return new DirectJobRepository(job);
    }

    private static AsyncJob newJob() {
        return newJob(Duration.ofMinutes(5));
    }

    private static AsyncJob newJob(Duration timeout) {
        return AsyncJob.create(TENANT_ID, 1L, JOB_ID, "file.parse", "file", "file-1", Map.of(), 2, null, io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED, 0, timeout, null, NOW.minusSeconds(2));
    }

    private void addEvidence(AsyncJobRepository repository, Map<String, Object> evidence) {
        new AsyncJobProgressService(repository, clock).updateStepResult(TENANT_ID,
                1L,
                JOB_ID,
                "prepare.callback",
                AsyncJobStepStatus.SUCCEEDED,
                evidence,
                null);
    }

    private static AsyncJobResult preparedWaitingResult() {
        return preparedWaitingResult(Map.of("stage", "EXTRACT"));
    }

    private static AsyncJobResult preparedWaitingResult(Map<String, Object> preparationPayload) {
        return AsyncJobResult.waitingForPreparedCallback(
                "waiting for callback",
                Map.of("stage", "EXTRACT"),
                new AsyncJobWaitingCallbackPreparation("file_parse", preparationPayload)
        );
    }

    private static List<AsyncJobStep> handlerSteps() {
        return List.of(AsyncJobStep.succeeded("handler.stage", Map.of("stage", "EXTRACT")));
    }

    private static void assertRepositoryJobUnchanged(AsyncJobRepository repository) {
        AsyncJob job = repository.findById(TENANT_ID, JOB_ID).orElseThrow();

        assertThat(job.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(job.steps()).isEmpty();
    }

    private static AsyncJobRepository transactionalRepository(ReceiptDatabase database) {
        AsyncJob job = newJob();
        job.markRunning(NOW.minusSeconds(1));
        return new JdbcJobProjectionRepository(database, job);
    }

    private static final class ReceiptHook implements AsyncJobWaitingCallbackPreparationHook {

        private final ReceiptDatabase database;
        private final String evidenceStepName;
        private final Map<String, Object> evidence;
        private final boolean throwAfterReceipt;
        private int prepareCalls;
        private boolean dispatcherSawReceiptDuringPrepare;

        private ReceiptHook(
                ReceiptDatabase database,
                String evidenceStepName,
                Map<String, Object> evidence,
                boolean throwAfterReceipt
        ) {
            this.database = database;
            this.evidenceStepName = evidenceStepName;
            this.evidence = evidence;
            this.throwAfterReceipt = throwAfterReceipt;
        }

        @Override
        public String jobType() {
            return "file.parse";
        }

        @Override
        public AsyncJobWaitingCallbackPrepared prepare(
                AsyncJob job,
                AsyncJobWaitingCallbackPreparation preparation,
                Instant now
        ) {
            prepareCalls += 1;
            if (database != null) {
                database.writeReceipt("receipt-1");
                dispatcherSawReceiptDuringPrepare = database.dispatcherReceiptCount() > 0;
            }
            if (throwAfterReceipt) {
                throw new IllegalStateException("hook failure");
            }
            return new AsyncJobWaitingCallbackPrepared(evidenceStepName, evidence);
        }

        @Override
        public void cancel(AsyncJob job, Instant now) {
        }
    }

    private static final class ThrowingSaveRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final AsyncJobRepository delegate;

        private ThrowingSaveRepository(AsyncJobRepository delegate) {
            this.delegate = delegate;
        }
        public void save(AsyncJob job) {
            throw new IllegalStateException("job save failed");
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return delegate.findById(jobId);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return delegate.findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return delegate.findByIdempotencyKey(executionScope, tenantId, sourceAppId, idempotencyKey);
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return delegate.findNextRunnable(now);
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return delegate.findRunnable(now, limit);
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return delegate.findRunnable(tenantId, now, limit);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return delegate.findByIdForUpdate(tenantId, jobId);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("test fixture does not support claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class RecordingCancellationHook implements AsyncJobHook {

        private final List<String> events = new java.util.ArrayList<>();

        @Override
        public void onCancelled(AsyncJob job) {
            events.add("CANCELLED:" + job.jobId());
        }
    }

    private static final class DirectJobRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }


        private AsyncJob job;

        private DirectJobRepository(AsyncJob job) {
            this.job = job;
        }
        public void save(AsyncJob job) {
            this.job = job;
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            this.job = job;
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return this.job.jobId().equals(jobId) ? Optional.of(this.job) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return this.job.tenantId().equals(tenantId) && this.job.jobId().equals(jobId)
                    ? Optional.of(this.job)
                    : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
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
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("test fixture does not support claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class JdbcJobProjectionRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final ReceiptDatabase database;
        private AsyncJob stored;

        private JdbcJobProjectionRepository(ReceiptDatabase database, AsyncJob stored) {
            this.database = database;
            this.stored = stored;
        }
        public void save(AsyncJob job) {
            AsyncJob savedJob = copy(job);
            database.transactionJdbcTemplate.update(
                    "update async_job_projection set status = ?, step_count = ? where job_id = ?",
                    job.status().name(),
                    job.steps().size(),
                    job.jobId()
            );
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                stored = savedJob;
                return;
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    stored = savedJob;
                }
            });
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return stored.jobId().equals(jobId) ? Optional.of(copy(stored)) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return stored.tenantId().equals(tenantId) && stored.jobId().equals(jobId)
                    ? Optional.of(copy(stored))
                    : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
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

        private static AsyncJob copy(AsyncJob job) {
            return AsyncJob.rehydrate(
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    job.requestedBy(),
                    job.jobType(),
                    job.bizType(),
                    job.bizId(),
                    job.payload(),
                    job.maxAttempts(),
                    job.idempotencyKey(),
                    job.triggerMode(),
                    job.priority(),
                    job.timeoutAt(),
                    job.traceId(),
                    job.createdAt(),
                    job.steps(),
                    job.status(),
                    job.attempts(),
                    job.progressPercent(),
                    job.progressDescription(),
                    job.resultPayload(),
                    job.lastError(),
                    job.nextRunAt(),
                    job.startedAt(),
                    job.finishedAt(),
                    job.updatedAt(),
                    job.versionNo(),
                    job.cancellationRequestedAt()
            );
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("test fixture does not support claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class ReceiptDatabase {

        private final String databaseUrl = "jdbc:h2:mem:callback_receipt_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
        private final DriverManagerDataSource dataSource = new DriverManagerDataSource(
                databaseUrl,
                "sa",
                ""
        );
        private final DriverManagerDataSource dispatcherDataSource = new DriverManagerDataSource(databaseUrl, "sa", "");
        private final JdbcTemplate transactionJdbcTemplate = new JdbcTemplate(dataSource);
        private final JdbcTemplate dispatcherJdbcTemplate = new JdbcTemplate(dispatcherDataSource);

        private ReceiptDatabase() {
            transactionJdbcTemplate.execute("create table callback_receipt (receipt_id varchar(64) primary key)");
            transactionJdbcTemplate.execute(
                    "create table async_job_projection (job_id bigint primary key, status varchar(32), step_count integer)"
            );
            transactionJdbcTemplate.update(
                    "insert into async_job_projection (job_id, status, step_count) values (?, ?, ?)",
                    JOB_ID,
                    AsyncJobStatus.RUNNING.name(),
                    0
            );
        }

        private DataSourceTransactionManager transactionManager() {
            return new DataSourceTransactionManager(dataSource);
        }

        private TransactionTemplate transactionTemplate() {
            return new TransactionTemplate(transactionManager());
        }

        private void writeReceipt(String receiptId) {
            transactionJdbcTemplate.update("insert into callback_receipt (receipt_id) values (?)", receiptId);
        }

        private int dispatcherReceiptCount() {
            return dispatcherJdbcTemplate.queryForObject("select count(*) from callback_receipt", Integer.class);
        }

        private void assertJobProjectionUnchanged() {
            assertThat(dispatcherJdbcTemplate.queryForObject(
                    "select status from async_job_projection where job_id = ?",
                    String.class,
                    JOB_ID
            )).isEqualTo(AsyncJobStatus.RUNNING.name());
            assertThat(dispatcherJdbcTemplate.queryForObject(
                    "select step_count from async_job_projection where job_id = ?",
                    Integer.class,
                    JOB_ID
            )).isZero();
        }
    }

    private static final class RollbackOnlyTransactionTemplate extends TransactionTemplate {

        private RollbackOnlyTransactionTemplate(DataSourceTransactionManager transactionManager) {
            super(transactionManager);
        }

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return super.execute(status -> {
                T result = action.doInTransaction(status);
                status.setRollbackOnly();
                return result;
            });
        }
    }
}
