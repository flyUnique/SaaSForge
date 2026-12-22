package io.saasforge.app.ocr;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.adapter.persistence.mybatis.MybatisPlusOcrRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.OcrRecognitionSubmitResult;
import io.saasforge.ocr.application.SubmitOcrRecognitionCommand;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** Real schema, repositories, transaction and exact file source identity; only storage/provider IO is controlled. */
@Testcontainers
class OcrSubmissionPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static final long TENANT = 11L;
    private static final long USER = 101L;
    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactionManager;
    private static MybatisPlusOcrRecognitionRepository recognitions;
    private static MybatisPlusAsyncJobRepository jobs;
    private static MybatisPlusFileRepository fileRepository;
    private final AtomicLong ids = new AtomicLong(800000L);
    private final AtomicInteger providerCalls = new AtomicInteger();
    private final AtomicInteger secondaryProviderCalls = new AtomicInteger();
    private final AtomicInteger presigns = new AtomicInteger();
    private FileApplicationService files;
    private OcrApplicationService service;
    private OcrAsyncJobHandler handler;
    private OcrProvider provider;
    private OcrProvider secondaryProvider;
    private OcrProviderRegistry providers;
    private Consumer<AsyncJob> onTrigger = job -> { };

    @BeforeAll
    static void schema() throws Exception {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PlatformSchemaFixture.initialize(source);
        for (long app : List.of(21L, 22L)) PlatformSchemaFixture.seedScope(source, app, TENANT);
        jdbc = new JdbcTemplate(source);
        transactionManager = new DataSourceTransactionManager(source);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        configuration.addMapper(OcrRecognitionMapper.class);
        configuration.addMapper(AsyncJobMapper.class);
        configuration.addMapper(FileAssetMapper.class);
        configuration.addMapper(FileBindingMapper.class);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        factory.setPlugins(interceptor);
        var sessions = new SqlSessionTemplate(factory.getObject());
        recognitions = new MybatisPlusOcrRecognitionRepository(sessions.getMapper(OcrRecognitionMapper.class));
        var jobMapper = sessions.getMapper(AsyncJobMapper.class);
        jobs = new MybatisPlusAsyncJobRepository(jobMapper, new JsonMapper(),
                new MybatisAsyncJobDeletion(jobMapper, transactionManager, List.of()));
        fileRepository = new MybatisPlusFileRepository(sessions.getMapper(FileAssetMapper.class), sessions.getMapper(FileBindingMapper.class));
    }

    @BeforeEach
    void fixture() {
        jdbc.execute("truncate ocr_recognition, async_job, file_binding, file_asset");
        var storage = mock(ObjectStoragePort.class);
        when(storage.createPresignedAccess(any())).thenAnswer(call -> {
            presigns.incrementAndGet();
            return new PresignedAccessResponse(URI.create("https://files.example.test/ocr.png"), "GET", Map.of(), NOW.plusSeconds(60));
        });
        files = new FileApplicationService(fileRepository, storage, ids::incrementAndGet, () -> "test-file-code", CLOCK,
                new FileProperties(), List.of());
        provider = new OcrProvider() {
            @Override public String providerCode() { return "controlled-ocr"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                providerCalls.incrementAndGet();
                var layout = new OcrLayoutBuilder("controlled-ocr", null, null, null);
                layout.field("name", "example", 99, layout.region(List.of(new OcrLayout.Point(10, 10),
                        new OcrLayout.Point(50, 10), new OcrLayout.Point(50, 30), new OcrLayout.Point(10, 30))), "/Response/Name");
                List<OcrField> fields = new java.util.ArrayList<>(List.of(new OcrField("name", "example", 99.0)));
                if (request.recognitionType() == OcrRecognitionType.ID_CARD) {
                    fields.add(new OcrField("birthDate", "2000-01-01", 95.0));
                    fields.add(new OcrField("dateOfBirth", "2000-01-01", 95.0));
                    layout.field("birthDate", "2000-01-01", 95, null, "/Response/Birth");
                }
                return new OcrProviderResult("controlled-request", request.recognitionType().name(),
                        fields, List.of(), List.of(), List.of(), layout.build(request.recognitionType()));
            }
        };
        secondaryProvider = new OcrProvider() {
            @Override public String providerCode() { return "secondary-ocr"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                secondaryProviderCalls.incrementAndGet();
                return new OcrProviderResult("secondary-request", request.recognitionType().name(),
                        List.of(new OcrField("name", "secondary", 0.95)), List.of(), List.of(), List.of());
            }
        };
        providers = new OcrProviderRegistry(List.of(provider, secondaryProvider), "controlled-ocr");
        service = service(jobs);
        handler = new OcrAsyncJobHandler(files, providers, service, OcrSubmissionPostgresTest::app);
        seed(21L, "FILE-A", 1001L);
        seed(22L, "FILE-B", 1002L);
    }

    @ParameterizedTest
    @ValueSource(longs = {21L, 22L})
    void fastWorkerSeesCommittedLinkAndPersistsCorrectResult(long appId) {
        var result = new AtomicReference<AsyncJobResult>();
        onTrigger = job -> result.set(CompletableFuture.supplyAsync(() -> handler.handle(job))
                .orTimeout(10, TimeUnit.SECONDS).join());
        var submitted = service.submit(command(appId, file(appId), "fast"));
        assertThat(result.get().succeeded()).isTrue();
        var recognition = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(recognition.asyncJobId()).isEqualTo(submitted.jobId());
        assertThat(recognition.providerCode()).isEqualTo("controlled-ocr");
        assertThat(recognition.completedAt()).isEqualTo(NOW);
        assertThat(recognition.resultPayload()).contains("example");
        var restored = new JsonMapper().readValue(recognition.resultPayload(), OcrProviderResult.class);
        var layoutPage = restored.layout().pages().getFirst();
        assertThat(layoutPage.fields().getFirst().sourceBlockIds()).containsExactly(layoutPage.blocks().getFirst().id());
        assertThat(layoutPage.blocks().getFirst().providerPath()).isEqualTo("/Response/Name");
        assertThat(layoutPage.blocks().getFirst().region().pixelPolygon()).hasSize(4);
        assertThat(layoutPage.blocks().getFirst().region().normalizedPolygon()).isEmpty();
        assertThat(layoutPage.blocks().getFirst().confidence()).isEqualTo(0.99);
        assertThat(recognitions.findById(TENANT, other(appId), submitted.recognitionId())).isEmpty();
        assertThat(providerCalls).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {21L, 22L})
    void acceptedRouteSurvivesDefaultChangesAndOnlyExplicitlySelectedVendorIsCalled(long appId) {
        providers = new OcrProviderRegistry(List.of(provider, secondaryProvider), "secondary-ocr");
        service = service(jobs);
        var request = command(appId, file(appId), "routed");
        var submitted = service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "secondary-ocr"));
        assertThat(jobs.findById(TENANT, appId, submitted.jobId()).orElseThrow().payload())
                .containsEntry("providerCode", "secondary-ocr");
        assertThat(recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow().providerCode())
                .isEqualTo("secondary-ocr");
        providers = new OcrProviderRegistry(List.of(provider, secondaryProvider), "controlled-ocr");
        service = service(jobs);
        handler = new OcrAsyncJobHandler(files, providers, service, OcrSubmissionPostgresTest::app);
        assertThat(service.submit(request).recognitionId()).isEqualTo(submitted.recognitionId());
        assertThatThrownBy(() -> service.submit(new SubmitOcrRecognitionCommand(request.context(), request.fileCode(),
                request.recognitionType(), request.idempotencyKey(), "controlled-ocr")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(handler.handle(jobs.findById(TENANT, appId, submitted.jobId()).orElseThrow()).succeeded()).isTrue();
        assertThat(secondaryProviderCalls).hasValue(1);
        assertThat(providerCalls).hasValue(0);
        assertThat(recognitions.findById(TENANT, other(appId), submitted.recognitionId())).isEmpty();
        var completed = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(completed.providerCode()).isEqualTo("secondary-ocr");
        assertThat(completed.resultPayload()).contains("secondary-request");
    }

    @Test
    void historicalTaskFreezesOneProviderUnderSubmissionLockAndKeepsItAfterRestart() {
        var submitted = service.submit(command(21L, "FILE-A", "historical"));
        jdbc.update("update ocr_recognition set provider_code = null where id = ?", submitted.recognitionId());
        jdbc.update("update async_job set payload = payload - 'providerCode' where job_id = ?", submitted.jobId());
        providers = new OcrProviderRegistry(List.of(provider), null);
        service = service(jobs);
        var first = CompletableFuture.supplyAsync(() -> service.providerCodeForProcessing(TENANT, 21L,
                submitted.recognitionId(), submitted.jobId(), "FILE-A", OcrRecognitionType.GENERAL_TEXT, null));
        var second = CompletableFuture.supplyAsync(() -> service.providerCodeForProcessing(TENANT, 21L,
                submitted.recognitionId(), submitted.jobId(), "FILE-A", OcrRecognitionType.GENERAL_TEXT, null));
        assertThat(first.orTimeout(10, TimeUnit.SECONDS).join()).isEqualTo("controlled-ocr");
        assertThat(second.orTimeout(10, TimeUnit.SECONDS).join()).isEqualTo("controlled-ocr");
        assertThat(recognitions.findById(TENANT, 21L, submitted.recognitionId()).orElseThrow().providerCode())
                .isEqualTo("controlled-ocr");
        providers = new OcrProviderRegistry(List.of(provider, secondaryProvider), "secondary-ocr");
        service = service(jobs);
        handler = new OcrAsyncJobHandler(files, providers, service, OcrSubmissionPostgresTest::app);
        assertThat(handler.handle(jobs.findById(TENANT, 21L, submitted.jobId()).orElseThrow()).succeeded()).isTrue();
        assertThat(providerCalls).hasValue(1);
        assertThat(secondaryProviderCalls).hasValue(0);
    }

    @Test
    void ambiguousHistoricalRouteIsRejectedBeforeAnyProviderOrFileUrl() {
        var submitted = service.submit(command(21L, "FILE-A", "ambiguous"));
        jdbc.update("update ocr_recognition set provider_code = null where id = ?", submitted.recognitionId());
        jdbc.update("update async_job set payload = payload - 'providerCode' where job_id = ?", submitted.jobId());
        var result = handler.handle(jobs.findById(TENANT, 21L, submitted.jobId()).orElseThrow());
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("OCR_PROVIDER_SELECTION_REQUIRED");
        assertThat(recognitions.findById(TENANT, 21L, submitted.recognitionId()).orElseThrow().providerCode()).isNull();
        assertThat(presigns).hasValue(0);
        assertThat(providerCalls).hasValue(0);
        assertThat(secondaryProviderCalls).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(longs = {21L, 22L})
    void documentFieldAliasesRetainTheirExactEvidenceAfterJsonbRoundTrip(long appId) {
        var submitted = service.submit(new SubmitOcrRecognitionCommand(context(appId, USER), file(appId),
                OcrRecognitionType.ID_CARD, "document-evidence"));
        var outcome = handler.handle(jobs.findById(TENANT, appId, submitted.jobId()).orElseThrow());
        assertThat(outcome.succeeded()).isTrue();
        var stored = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        var layoutPage = new JsonMapper().readValue(stored.resultPayload(), OcrProviderResult.class).layout().pages().getFirst();
        var original = layoutPage.fields().stream().filter(field -> field.key().equals("birthDate")).findFirst().orElseThrow();
        var alias = layoutPage.fields().stream().filter(field -> field.key().equals("dateOfBirth")).findFirst().orElseThrow();
        assertThat(alias.derivedFrom()).isEqualTo(original.id());
        assertThat(alias.sourceBlockIds()).isEqualTo(original.sourceBlockIds());
        assertThat(alias.providerPath()).isEqualTo("/Response/Birth");
        assertThat(alias.confidence()).isEqualTo(0.95);
        assertThat(recognitions.findById(TENANT, other(appId), submitted.recognitionId())).isEmpty();
    }

    @Test
    void failedJobInsertRollsBackRecognitionAndRetryCreatesOneCompleteSubmission() {
        AsyncJobRepository failing = spy(jobs);
        doThrow(new IllegalStateException("controlled insertion failure")).when(failing).insert(any());
        assertThatThrownBy(() -> service(failing).submit(command(21L, "FILE-A", "retry")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count("ocr_recognition")).isZero();
        assertThat(count("async_job")).isZero();
        var retried = service.submit(command(21L, "FILE-A", "retry"));
        assertThat(retried.reusedExisting()).isFalse();
        assertThat(retried.jobId()).isNotNull();
        assertThat(count("ocr_recognition")).isEqualTo(1);
        assertThat(count("async_job")).isEqualTo(1);
    }

    @Test
    void failedRecognitionLinkRollsBackBothRecordsAndDoesNotDispatch() {
        var failing = spy(recognitions);
        doThrow(new IllegalStateException("controlled link failure")).when(failing)
                .save(argThat(value -> value.asyncJobId() != null));
        AtomicInteger dispatches = new AtomicInteger();
        onTrigger = job -> dispatches.incrementAndGet();

        assertThatThrownBy(() -> service(failing, jobs).submit(command(21L, "FILE-A", "link-failure")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(count("ocr_recognition")).isZero();
        assertThat(count("async_job")).isZero();
        assertThat(dispatches).hasValue(0);
        assertThat(service.submit(command(21L, "FILE-A", "link-failure")).reusedExisting()).isFalse();
        assertThat(dispatches).hasValue(1);
    }

    @Test
    void joinsOuterTransactionWithoutDispatchingBeforeCommitOrAfterRollback() {
        AtomicInteger dispatches = new AtomicInteger();
        onTrigger = job -> dispatches.incrementAndGet();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            service.submit(command(21L, "FILE-A", "outer"));
            assertThat(dispatches).hasValue(0);
            assertThat(CompletableFuture.supplyAsync(() -> count("ocr_recognition")).join()).isZero();
            status.setRollbackOnly();
        });
        assertThat(dispatches).hasValue(0);
        assertThat(count("ocr_recognition")).isZero();
        assertThat(count("async_job")).isZero();
    }

    @Test
    void concurrentIdenticalRequestsReuseOneJobAndDifferentAppsStayIndependent() {
        CountDownLatch start = new CountDownLatch(1);
        var first = CompletableFuture.supplyAsync(() -> submitAfter(start, 21L));
        var second = CompletableFuture.supplyAsync(() -> submitAfter(start, 21L));
        var otherApp = CompletableFuture.supplyAsync(() -> submitAfter(start, 22L));
        start.countDown();
        var a = first.orTimeout(15, TimeUnit.SECONDS).join();
        var b = second.orTimeout(15, TimeUnit.SECONDS).join();
        var c = otherApp.orTimeout(15, TimeUnit.SECONDS).join();
        assertThat(a.recognitionId()).isEqualTo(b.recognitionId()).isNotEqualTo(c.recognitionId());
        assertThat(a.jobId()).isEqualTo(b.jobId()).isNotEqualTo(c.jobId());
        assertThat(count("ocr_recognition")).isEqualTo(2);
        assertThat(count("async_job")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(longs = {21L, 22L})
    void rejectsCrossAppButAcceptsAnotherAuthenticatedActorWithoutFilePermissions(long appId) {
        assertThatThrownBy(() -> service.submit(command(appId, file(other(appId)), "cross-app")))
                .isInstanceOf(FileAccessDeniedException.class);
        var stranger = new SubmitOcrRecognitionCommand(context(appId, USER + 1), file(appId), OcrRecognitionType.GENERAL_TEXT, "owner");
        assertThat(count("ocr_recognition")).isZero();
        assertThat(count("async_job")).isZero();
        var accepted = service.submit(stranger);
        assertThat(recognitions.findById(TENANT, appId, accepted.recognitionId())).isPresent();
        assertThat(count("ocr_recognition")).isEqualTo(1);
        assertThat(count("async_job")).isEqualTo(1);
        assertThat(presigns).hasValue(0);
    }

    @Test
    void workerRejectsRevokedSourceAndCannotSubstituteNewBindingWithSameCoordinates() {
        var submitted = service.submit(command(21L, "FILE-A", "revoked"));
        var original = fileRepository.findBindingsByFileId(TENANT, 21L, 1001L).getFirst();
        fileRepository.saveBinding(original.unbind(FileActorType.SYS_USER, USER, null, NOW.plusSeconds(1)));
        fileRepository.saveBinding(new FileBinding(3001L, TENANT, 21L, 1001L, original.bizType(), original.bizId(), original.bizRole(),
                FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, USER, NOW.plusSeconds(2), null, null, null, null, null));
        var outcome = handler.handle(jobs.findById(TENANT, 21L, submitted.jobId()).orElseThrow());
        assertThat(outcome.succeeded()).isFalse();
        assertThat(outcome.retryable()).isFalse();
        assertThat(presigns).hasValue(0);
        assertThat(providerCalls).hasValue(0);
        assertThat(recognitions.findById(TENANT, 21L, submitted.recognitionId()).orElseThrow().completedAt()).isNull();
    }

    @Test
    void duplicateSubmissionRechecksExactSourceBindingAndRejectsChangedRequest() {
        var first = service.submit(command(21L, "FILE-A", "same"));
        assertThat(service.submit(command(21L, "FILE-A", "same")).jobId()).isEqualTo(first.jobId());
        assertThatThrownBy(() -> service.submit(new SubmitOcrRecognitionCommand(context(21L, USER), "FILE-A",
                OcrRecognitionType.TABLE, "same"))).isInstanceOf(RuntimeException.class);
        var original = fileRepository.findBindingsByFileId(TENANT, 21L, 1001L).getFirst();
        fileRepository.saveBinding(original.unbind(FileActorType.SYS_USER, USER, null, NOW.plusSeconds(1)));
        assertThatThrownBy(() -> service.submit(command(21L, "FILE-A", "same"))).isInstanceOf(FileAccessDeniedException.class);
        assertThat(count("async_job")).isEqualTo(1);
    }

    private OcrApplicationService service(AsyncJobRepository repository) {
        return service(recognitions, repository);
    }

    private OcrApplicationService service(OcrRecognitionRepository recognitionRepository, AsyncJobRepository repository) {
        AsyncJobTrigger delegate = new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            @Override public void trigger(AsyncJob job) { onTrigger.accept(job); }
        };
        var jobService = new AsyncJobService(repository, ids::incrementAndGet, CLOCK, new SpringTransactionAwareAsyncJobTrigger(delegate));
        return new OcrApplicationService(recognitionRepository, jobService, new JsonMapper(), CLOCK,
                files, transactionManager, 7, providers);
    }

    private OcrRecognitionSubmitResult submitAfter(CountDownLatch start, long appId) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("submission start timed out");
            return service.submit(command(appId, file(appId), "concurrent"));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private static long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private void seed(long appId, String fileCode, long fileId) {
        fileRepository.saveAsset(new FileAsset(fileId, TENANT, fileCode, "image.png", "image/png", "png", 20L,
                "a".repeat(64), "test", "test", fileCode, null, FileUploadMode.DIRECT, null, null, null,
                FileAssetStatus.AVAILABLE, FileSensitivityLevel.NORMAL, FileActorType.SYS_USER, USER, NOW, NOW, null, 0L));
        fileRepository.saveBinding(new FileBinding(fileId + 1000L, TENANT, appId, fileId, "OCR_TEST_SOURCE", "document-" + fileId,
                "INPUT", FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, USER, NOW, null, null, null, null, null));
    }

    private static SubmitOcrRecognitionCommand command(long appId, String fileCode, String key) {
        return new SubmitOcrRecognitionCommand(context(appId, USER), fileCode, OcrRecognitionType.GENERAL_TEXT, key);
    }

    private static SecurityContext context(long appId, long actorId) {
        return new SecurityContext(new TenantContext(TENANT, "test", "INTERNAL", "Test", 0L), app(appId),
                new SecurityActor(PrincipalType.SYS_USER, actorId, "Test", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "ocr-pg-test");
    }

    private static AppContext app(Long appId) { return new AppContext(appId, "app-" + appId, "Test", 0L); }
    private static long other(long appId) { return appId == 21L ? 22L : 21L; }
    private static String file(long appId) { return appId == 21L ? "FILE-A" : "FILE-B"; }
}
