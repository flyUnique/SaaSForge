package io.saasforge.ocr.application;

import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OcrSubmissionRegressionTest {
    @ParameterizedTest
    @ValueSource(strings = {"TEST-PROVIDER", " TEST-PROVIDER "})
    void historicalProviderSpellingAllowsExplicitReplayWithoutChangingTheStoredFact(String storedCode) {
        Fixture f = new Fixture();
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        var submitted = f.service.submit(request);
        f.service.completeRecognition(10L, 1L, submitted.recognitionId(), "test-provider",
                new io.saasforge.ocr.domain.OcrProviderResult("stored-request", null, List.of(), List.of(), List.of(), List.of()));
        f.rows.put(submitted.recognitionId(), withStoredProvider(f.rows.get(submitted.recognitionId()), storedCode));
        var job = f.jobs.get(submitted.jobId());
        var oldPayload = new LinkedHashMap<>(job.payload());
        oldPayload.remove("providerCode");
        f.jobs.put(job.jobId(), AsyncJob.create(job.tenantId(), job.sourceAppId(), job.jobId(), job.requestedBy(),
                job.jobType(), job.bizType(), job.bizId(), oldPayload, job.maxAttempts(), job.idempotencyKey(),
                job.triggerMode(), job.priority(), null, job.traceId(), Fixture.NOW));
        var afterProviderRemoval = f.service(new OcrProviderRegistry(List.of(provider("test-other")), null));
        var repeated = afterProviderRemoval.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "test-provider"));
        assertThat(repeated.recognitionId()).isEqualTo(submitted.recognitionId());
        assertThat(repeated.reusedExisting()).isTrue();
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo(storedCode);
        assertThat(f.rows.get(submitted.recognitionId()).resultPayload()).contains("stored-request");
        assertThat(f.authorizations).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TEST-PROVIDER", " TEST-PROVIDER "})
    void canonicalTaskProviderMatchesHistoricalSpellingAndStillRejectsAnotherProvider(String storedCode) {
        Fixture f = new Fixture(registry("test-other"));
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        var submitted = f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "test-provider"));
        f.rows.put(submitted.recognitionId(), withStoredProvider(f.rows.get(submitted.recognitionId()), storedCode));
        assertThat(f.service.providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, "test-provider")).isEqualTo("test-provider");
        assertThatThrownBy(() -> f.service.providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, "test-other")).isInstanceOf(IllegalArgumentException.class);
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo(storedCode);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TEST-PROVIDER", " TEST-PROVIDER "})
    void completingHistoricalProviderUsesItsCanonicalIdentityAndPreservesItsOriginalSpelling(String storedCode) {
        Fixture f = new Fixture();
        var submitted = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        f.rows.put(submitted.recognitionId(), withStoredProvider(f.rows.get(submitted.recognitionId()), storedCode));
        var result = new io.saasforge.ocr.domain.OcrProviderResult("completed-request", null, List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> f.service.completeRecognition(10L, 1L, submitted.recognitionId(), "test-other", result))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(f.rows.get(submitted.recognitionId()).completedAt()).isNull();
        f.service.completeRecognition(10L, 1L, submitted.recognitionId(), "test-provider", result);
        assertThat(f.rows.get(submitted.recognitionId()).completedAt()).isEqualTo(Fixture.NOW);
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo(storedCode);
        assertThat(f.rows.get(submitted.recognitionId()).resultPayload()).contains("completed-request");
    }

    @Test
    void explicitProviderIsCanonicalizedAndFrozenInRecognitionAndTask() {
        Fixture f = new Fixture(registry("test-other"));
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        var submitted = f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), " TEST-PROVIDER "));
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo("test-provider");
        assertThat(f.jobs.get(submitted.jobId()).payload()).containsEntry("providerCode", "test-provider");
    }

    @Test
    void unknownProviderDoesNotCreateRecordsOrAuthorizeAFile() {
        Fixture f = new Fixture();
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        assertThatThrownBy(() -> f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "unregistered")))
                .isInstanceOf(OcrCapabilityException.class).extracting("retryable").isEqualTo(false);
        assertThat(f.rows).isEmpty();
        assertThat(f.jobs).isEmpty();
        assertThat(f.authorizations).isZero();
    }

    @Test
    void sameExplicitKeyCannotChangeTheAcceptedProvider() {
        Fixture f = new Fixture(registry("test-provider"));
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        f.service.submit(request);
        assertThatThrownBy(() -> f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "test-other")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(f.rows).hasSize(1);
        assertThat(f.jobs).hasSize(1);
    }

    @Test
    void replayWithoutAProviderKeepsTheAcceptedRouteAfterDefaultChanges() {
        Fixture f = new Fixture(registry("test-provider"));
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        var first = f.service.submit(request);
        var repeated = f.service(registry("test-other")).submit(request);
        assertThat(repeated.recognitionId()).isEqualTo(first.recognitionId());
        assertThat(repeated.reusedExisting()).isTrue();
        assertThat(f.rows.get(first.recognitionId()).providerCode()).isEqualTo("test-provider");
        assertThat(f.authorizations).isEqualTo(2);
    }

    @Test
    void completedRecognitionCanBeReusedAfterItsOriginalProviderIsRemoved() {
        Fixture f = new Fixture();
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        var first = f.service.submit(request);
        f.service.completeRecognition(10L, 1L, first.recognitionId(), "test-provider",
                new io.saasforge.ocr.domain.OcrProviderResult("stored-request", null, List.of(), List.of(), List.of(), List.of()));
        var afterProviderRemoval = f.service(new OcrProviderRegistry(List.of(provider("test-other")), null));
        assertThat(afterProviderRemoval.submit(request).recognitionId()).isEqualTo(first.recognitionId());
        assertThat(afterProviderRemoval.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "test-provider")).recognitionId())
                .isEqualTo(first.recognitionId());
        assertThat(f.rows.get(first.recognitionId()).resultPayload()).contains("stored-request");
        assertThat(f.jobs).hasSize(1);
        assertThat(f.authorizations).isEqualTo(3);
        assertThatThrownBy(() -> afterProviderRemoval.providerCodeForProcessing(10L, 1L, first.recognitionId(), first.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, "test-provider")).isInstanceOf(OcrCapabilityException.class);
    }

    @Test
    void automaticallyGeneratedKeysKeepOldDefaultAndSeparateExplicitProviders() {
        Fixture f = new Fixture(registry("test-provider"));
        var request = command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT);
        f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(), request.recognitionType(), null));
        f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(), request.recognitionType(), null, "test-provider"));
        f.service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(), request.recognitionType(), null, "test-other"));
        assertThat(f.rows.values()).extracting(OcrRecognition::idempotencyKey).containsExactlyInAnyOrder(
                "ocr:FILE-A:GENERAL_TEXT", "ocr:FILE-A:GENERAL_TEXT:test-provider", "ocr:FILE-A:GENERAL_TEXT:test-other");
        assertThat(f.jobs).hasSize(3);
    }

    @Test
    void workerUsesFrozenRouteAndRejectsAPayloadThatChangesIt() {
        Fixture f = new Fixture(registry("test-provider"));
        var submitted = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        var afterDefaultChange = f.service(registry("test-other"));
        assertThat(afterDefaultChange.providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, "test-provider")).isEqualTo("test-provider");
        assertThatThrownBy(() -> afterDefaultChange.providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, "test-other")).isInstanceOf(IllegalArgumentException.class);
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo("test-provider");
    }

    @Test
    void oldPayloadUsesItsPersistedRouteEvenWithMultipleProviders() {
        Fixture f = new Fixture(registry("test-provider"));
        var submitted = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThat(f.service(registry("test-other")).providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, null)).isEqualTo("test-provider");
    }

    @Test
    void oldUnroutedTaskCannotGuessAmongMultipleProvidersEvenWithADefault() {
        Fixture f = new Fixture(registry("test-provider"));
        var submitted = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        f.rows.put(submitted.recognitionId(), withoutProvider(f.rows.get(submitted.recognitionId())));
        assertThatThrownBy(() -> f.service.providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, null)).isInstanceOf(OcrCapabilityException.class);
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isNull();
    }

    @Test
    void oldUnroutedTaskFreezesTheOnlyProviderBeforeProcessingAndKeepsItAcrossRestarts() {
        Fixture f = new Fixture();
        var submitted = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        f.rows.put(submitted.recognitionId(), withoutProvider(f.rows.get(submitted.recognitionId())));
        assertThat(f.service.providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, null)).isEqualTo("test-provider");
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo("test-provider");
        assertThat(f.service(registry("test-other")).providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(),
                "FILE-A", OcrRecognitionType.GENERAL_TEXT, null)).isEqualTo("test-provider");
        assertThatThrownBy(() -> f.service(new OcrProviderRegistry(List.of(provider("test-other")), null))
                .providerCodeForProcessing(10L, 1L, submitted.recognitionId(), submitted.jobId(), "FILE-A",
                        OcrRecognitionType.GENERAL_TEXT, null)).isInstanceOf(OcrCapabilityException.class);
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo("test-provider");
    }

    @Test
    void completionCannotReplaceTheAcceptedProvider() {
        Fixture f = new Fixture(registry("test-provider"));
        var submitted = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThatThrownBy(() -> f.service.completeRecognition(10L, 1L, submitted.recognitionId(), "test-other",
                new io.saasforge.ocr.domain.OcrProviderResult("request", null, List.of(), List.of(), List.of(), List.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(f.rows.get(submitted.recognitionId()).completedAt()).isNull();
        assertThat(f.rows.get(submitted.recognitionId()).providerCode()).isEqualTo("test-provider");
    }

    static OcrProviderRegistry registry(String defaultCode) {
        return new OcrProviderRegistry(List.of(provider("test-provider"), provider("test-other")), defaultCode);
    }

    static OcrProvider provider(String code) {
        return new OcrProvider() {
            @Override public String providerCode() { return code; }
            @Override public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {
                return new io.saasforge.ocr.domain.OcrProviderResult("request", null, List.of(), List.of(), List.of(), List.of());
            }
        };
    }

    private static OcrRecognition withoutProvider(OcrRecognition value) {
        return withStoredProvider(value, null);
    }

    private static OcrRecognition withStoredProvider(OcrRecognition value, String providerCode) {
        return new OcrRecognition(value.id(), value.tenantId(), value.sourceAppId(), value.asyncJobId(), value.fileCode(),
                value.recognitionType(), providerCode, value.idempotencyKey(), value.resultPayload(), value.resultSummaryPayload(),
                value.providerRequestId(), value.providerErrorCode(), value.createdAt(), value.completedAt(), value.updatedAt(), value.versionNo());
    }

    @Test
    void configuredAttemptLimitAndOriginalBindingArePersistedInTheTask() {
        Fixture f = new Fixture();
        var result = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        var job = f.jobs.get(result.jobId());
        assertThat(job.maxAttempts()).isEqualTo(7);
        assertThat(job.payload()).containsEntry("sourceBindingId", "9001")
                .containsEntry("sourceBizType", "SOURCE").containsEntry("sourceBizId", "owner-7001")
                .containsEntry("sourceBizRole", "INPUT");
        assertThat(f.rows.get(result.recognitionId()).providerCode()).isEqualTo("test-provider");
        assertThat(job.payload()).containsEntry("providerCode", "test-provider");
    }

    @Test
    void fastWorkerStartsOnlyAfterRecognitionLinkCommits() {
        Fixture f = new Fixture();
        List<String> workerErrors = new CopyOnWriteArrayList<>();
        f.onTrigger = job -> {
            assertThat(f.transactions.commits).isEqualTo(1);
            try {
                f.service.requireRecognitionForProcessing(10L, 1L, Long.valueOf(job.bizId()), job.jobId(),
                        "FILE-A", OcrRecognitionType.GENERAL_TEXT);
            } catch (RuntimeException error) { workerErrors.add(error.getMessage()); }
        };
        var result = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThat(workerErrors).isEmpty();
        assertThat(f.rows.get(result.recognitionId()).asyncJobId()).isEqualTo(result.jobId());
        assertThat(f.triggers).isEqualTo(1);
    }

    @Test
    void jobInsertFailureRollsBackRecognitionAndAllowsCleanRetry() {
        Fixture f = new Fixture();
        f.failJobInsert = true;
        assertThatThrownBy(() -> f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)))
                .hasMessage("injected job insert failure");
        assertThat(f.rows).isEmpty();
        assertThat(f.jobs).isEmpty();
        assertThat(f.triggers).isZero();
        f.failJobInsert = false;
        var retry = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThat(retry.reusedExisting()).isFalse();
        assertThat(retry.jobId()).isNotNull();
    }

    @Test
    void sameKeyRejectsDifferentFile() {
        Fixture f = new Fixture();
        f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThatThrownBy(() -> f.service.submit(command(1L, 7001L, "FILE-B", OcrRecognitionType.GENERAL_TEXT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(f.jobs).hasSize(1);
    }

    @Test
    void sameKeyRejectsDifferentRecognitionType() {
        Fixture f = new Fixture();
        f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThatThrownBy(() -> f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.TABLE)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void duplicateReturnsActualJobStatusAndReauthorizesCaller() {
        Fixture f = new Fixture();
        var first = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        var repeated = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        assertThat(repeated.recognitionId()).isEqualTo(first.recognitionId());
        assertThat(repeated.status()).isEqualTo(f.jobs.get(first.jobId()).status());
        assertThat(f.authorizations).isEqualTo(2);
    }

    @Test
    void duplicateCannotBypassRevokedFileAuthorization() {
        Fixture f = new Fixture();
        f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        f.denyFile = true;
        assertThatThrownBy(() -> f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)))
                .isInstanceOf(FileAccessDeniedException.class);
    }

    @Test
    void sameTenantOtherAppCannotSubmitAnotherAppsFile() {
        Fixture f = new Fixture();
        assertThatThrownBy(() -> f.service.submit(command(2L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThat(f.rows).isEmpty();
        assertThat(f.jobs).isEmpty();
    }

    @Test
    void sameAppOtherOwnerCannotSubmitAnotherOwnersFile() {
        Fixture f = new Fixture();
        assertThatThrownBy(() -> f.service.submit(command(1L, 7002L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThat(f.rows).isEmpty();
    }

    @Test
    void orphanRecognitionIsRejectedInsteadOfReturningNullJob() {
        Fixture f = new Fixture();
        var first = f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT));
        f.rows.put(first.recognitionId(), f.rows.get(first.recognitionId()).withAsyncJobId(null, Fixture.NOW));
        assertThatThrownBy(() -> f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void concurrentSameKeySubmissionsReturnOneRecognitionAndOneJob() throws Exception {
        Fixture f = new Fixture();
        f.race = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)));
            var second = pool.submit(() -> f.service.submit(command(1L, 7001L, "FILE-A", OcrRecognitionType.GENERAL_TEXT)));
            assertThat(first.get(5, TimeUnit.SECONDS).recognitionId()).isEqualTo(second.get(5, TimeUnit.SECONDS).recognitionId());
        }
        assertThat(f.rows).hasSize(1);
        assertThat(f.jobs).hasSize(1);
        assertThat(f.triggers).isEqualTo(1);
    }

    static SubmitOcrRecognitionCommand command(Long appId, Long owner, String file, OcrRecognitionType type) {
        return new SubmitOcrRecognitionCommand(new SecurityContext(
                new TenantContext(10L, "tenant", "INTERNAL", "Tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, owner, "User", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace"), file, type, "same-key");
    }

    static final class Fixture {
        static final Instant NOW = Instant.parse("2026-10-22T00:00:00Z");
        final Map<Long, OcrRecognition> rows = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
        final Map<Long, AsyncJob> jobs = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
        final AtomicLong ids = new AtomicLong(8000);
        final ReentrantLock lock = new ReentrantLock();
        final SnapshotTransactions transactions = new SnapshotTransactions(rows, jobs);
        boolean failJobInsert;
        boolean denyFile;
        int authorizations;
        int triggers;
        CyclicBarrier race;
        Consumer<AsyncJob> onTrigger = job -> { };
        final FileApplicationService files = mock(FileApplicationService.class, call -> {
            if (call.getMethod().getName().equals("describeProcessingSource")) {
                authorizations++;
                SecurityContext context = call.getArgument(0);
                if (denyFile || context.appId() != 1L || context.actor().actorId() != 7001L)
                    throw new FileAccessDeniedException("file denied");
                return new io.saasforge.file.application.FileProcessingSource(
                        new io.saasforge.file.application.InternalFileDescriptor(call.getArgument(1), "input.png", "image/png", 4L, "a".repeat(64)),
                        9001L, new io.saasforge.file.application.ExpectedFileBinding("SOURCE", "owner-7001", "INPUT"));
            }
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
        });
        final OcrRecognitionRepository repository = mock(OcrRecognitionRepository.class, call -> {
            switch (call.getMethod().getName()) {
                case "lockSubmission" -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    lock.lock();
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void afterCompletion(int status) { lock.unlock(); }
                    });
                    return null;
                }
                case "save" -> {
                    OcrRecognition row = call.getArgument(0);
                    synchronized (rows) {
                        if (rows.values().stream().anyMatch(existing -> !existing.id().equals(row.id()) && existing.tenantId().equals(row.tenantId())
                                && existing.sourceAppId().equals(row.sourceAppId()) && existing.idempotencyKey().equals(row.idempotencyKey())))
                            throw new DuplicateKeyException("same recognition key");
                        rows.put(row.id(), row);
                    }
                    return null;
                }
                case "findByIdempotencyKey" -> {
                    Optional<OcrRecognition> found;
                    synchronized (rows) {
                        found = rows.values().stream().filter(row -> row.tenantId().equals(call.getArgument(0))
                                && row.sourceAppId().equals(call.getArgument(1)) && row.idempotencyKey().equals(call.getArgument(2))).findFirst();
                    }
                    if (race != null && !TransactionSynchronizationManager.isActualTransactionActive()) race.await(3, TimeUnit.SECONDS);
                    return found;
                }
                case "findById" -> { return Optional.ofNullable(rows.get(call.getArgument(2))); }
                default -> { return org.mockito.Answers.RETURNS_DEFAULTS.answer(call); }
            }
        });
        final AsyncJobRepository jobRepository = mock(AsyncJobRepository.class, call -> {
            if (call.getMethod().getName().equals("insert")) {
                if (failJobInsert) throw new IllegalStateException("injected job insert failure");
                AsyncJob job = call.getArgument(0);
                jobs.put(job.jobId(), job);
                return null;
            }
            if (call.getMethod().getName().equals("findByIdempotencyKey")) {
                synchronized (jobs) {
                    return jobs.values().stream().filter(job -> job.tenantId().equals(call.getArgument(1))
                            && job.sourceAppId().equals(call.getArgument(2)) && job.idempotencyKey().equals(call.getArgument(3))).findFirst();
                }
            }
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
        });
        final AsyncJobService jobService = new AsyncJobService(jobRepository, ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC),
                new SpringTransactionAwareAsyncJobTrigger(new AsyncJobTrigger() {
                    @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
                    @Override public void trigger(AsyncJob job) { triggers++; onTrigger.accept(job); }
                }));
        final OcrApplicationService service;
        Fixture() { this(new OcrProviderRegistry(List.of(provider("test-provider")), null)); }
        Fixture(OcrProviderRegistry providers) { service = service(providers); }
        OcrApplicationService service(OcrProviderRegistry providers) {
            return new OcrApplicationService(repository, jobService, new JsonMapper(), Clock.fixed(NOW, ZoneOffset.UTC), files, transactions, 7, providers);
        }
    }

    static final class SnapshotTransactions extends AbstractPlatformTransactionManager {
        final Map<Long, OcrRecognition> rows;
        final Map<Long, AsyncJob> jobs;
        final ThreadLocal<List<Map<?, ?>>> snapshots = new ThreadLocal<>();
        int commits;
        SnapshotTransactions(Map<Long, OcrRecognition> rows, Map<Long, AsyncJob> jobs) { this.rows = rows; this.jobs = jobs; }
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            snapshots.set(List.of(new LinkedHashMap<>(rows), new LinkedHashMap<>(jobs)));
        }
        @Override protected void doCommit(DefaultTransactionStatus status) { commits++; snapshots.remove(); }
        @Override @SuppressWarnings("unchecked") protected void doRollback(DefaultTransactionStatus status) {
            rows.clear(); rows.putAll((Map<Long, OcrRecognition>) snapshots.get().get(0));
            jobs.clear(); jobs.putAll((Map<Long, AsyncJob>) snapshots.get().get(1));
            snapshots.remove();
        }
    }
}
