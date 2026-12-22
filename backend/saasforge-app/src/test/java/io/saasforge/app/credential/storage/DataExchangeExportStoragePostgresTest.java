package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.dataexchange.adapter.file.DataExchangeExportStorageProof;
import io.saasforge.dataexchange.adapter.retention.DataExchangeRetentionContributor;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.export.ExportFileAttempt;
import io.saasforge.dataexchange.application.export.SubmitExportCommand;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

class DataExchangeExportStoragePostgresTest {
    private static final Duration EXPORT_WAIT = Duration.ofSeconds(30);

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void durableExportPublishesOneOwnedObject(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var minio = new OwnedMinioFixture();
                var peer = new NotificationStorageApplicationPostgresTest.CountingStoragePeer(URI.create(minio.endpoint()))) {
            database.start();
            var target = new Target(MybatisPlusIdGenerator.nextId(), "MINIO", minio.bucket(),
                    peer.endpoint(), "us-east-1", "us-east-1");
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class,
                    NotificationStorageApplicationPostgresTest.FixtureConfiguration.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("storageFixture",
                            new NotificationStorageApplicationPostgresTest.StorageFixture(target)))
                    .web(WebApplicationType.SERVLET).run("--server.address=127.0.0.1", "--server.port=0",
                            "--spring.datasource.url=" + database.getJdbcUrl(),
                            "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(),
                            "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                            "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=exchange-storage-fixture",
                            "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Exchange-Storage",
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-test-verification-code-secret")) {
                var user = session(app);
                var credentials = app.getBean(CredentialManagementService.class);
                app.getBean(StorageWriteLifecycle.class).registerTarget(target,
                        Execution.platform(user.tenantId(), "exchange-storage-fixture-registration"));
                var storage = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "exchange-storage",
                        "Export artifact storage", new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                app.getBean(ManagedStorageCredentials.class).bind(user, target.revisionId(), storage.id());

                var jdbc = app.getBean(JdbcTemplate.class);
                jdbc.execute("create table public.export_storage_fixture(id bigint, tenant_id bigint, source_app_id bigint)");
                jdbc.execute("insert into public.export_storage_fixture values (51,1,1),(52,2,1),(53,1,2),(54,1,1)");
                var publication = publishTemplate(app, database, user, MetadataScope.APP, true);
                long secondApp = 870L;
                PlatformSchemaFixture.seedScope(jdbc.getDataSource(), secondApp, user.tenantId());
                jdbc.update("""
                        insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                        values(?,?,?,'ACTIVE',now(),now(),now())
                        """, MybatisPlusIdGenerator.nextId(), user.tenantId(), secondApp);

                var original = new AtomicReference<FileStorageOperation>();
                var nativePort = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
                var loseResult = new AtomicBoolean();
                doAnswer(call -> {
                    FileStorageOperation operation = call.getArgument(0);
                    if (operation.systemProof() instanceof DataExchangeExportStorageProof.Result
                            && original.compareAndSet(null, operation)) {
                        int before = peer.connections();
                        rejectMismatchedOperations(app, operation, secondApp);
                        rejectChangedJobAfterAdmission(app, operation, publication.queryId());
                        assertThat(peer.connections()).as("connections from rejected storage uses").isEqualTo(before);
                    }
                    var result = call.callRealMethod();
                    if (loseResult.getAndSet(false)) throw new IllegalStateException("fixture dropped the completed PUT result");
                    return result;
                }).when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                var exports = app.getBean(DataExchangeExportApplicationService.class);
                var worker = app.getBean(AsyncJobWorker.class);
                var command = new SubmitExportCommand(user, publication.templateId(), "CSV", Map.of(), "owned-exchange-export");
                var submitted = exports.submit(command);
                await().atMost(EXPORT_WAIT).untilAsserted(() -> {
                    var job = worker.findById(submitted.jobId()).orElseThrow();
                    assertThat(job.status()).as("durable export status (%s)", job.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                });
                assertThat(exports.submit(command).jobId()).isEqualTo(submitted.jobId());
                assertThat(worker.runById(submitted.jobId())).isFalse();

                var job = worker.findById(submitted.jobId()).orElseThrow();
                assertThat(original.get()).isNotNull();
                assertThat(peer.connections()).as("native connections for the single export PUT").isOne();
                var object = jdbc.queryForObject("select object_key from file_asset where file_code=?", String.class,
                        job.resultPayload().get("resultFileCode"));
                try (var reader = MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                        .credentials(minio.access(), minio.secret()).build();
                     var response = reader.getObject(GetObjectArgs.builder().bucket(minio.bucket()).object(object).build())) {
                    assertThat(new String(response.readAllBytes(), StandardCharsets.UTF_8).lines()).containsExactly("id", "51", "54");
                }
                assertThat(jdbc.queryForList("""
                        select actor_type, actor_id, source_app_id, execution_tenant_id, execution_reference
                        from credential_use_log where credential_id=? and admission_phase='DISPATCH_ADMITTED'
                        """, storage.id())).singleElement().satisfies(row -> assertThat(row)
                        .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                        .containsEntry("source_app_id", user.appId()).containsEntry("execution_tenant_id", user.tenantId())
                        .containsEntry("execution_reference", "exchange-export:job:" + job.jobId() + ":attempt:1"));
                assertThat(jdbc.queryForList("""
                        select admission_phase from credential_use_log where credential_id=? order by id
                        """, String.class, storage.id())).containsExactly(
                                "ADMITTED", "DENIED", "ADMITTED", "DENIED", "ADMITTED", "DENIED",
                                "ADMITTED", "DENIED", "ADMITTED", "DISPATCH_ADMITTED");

                loseResult.set(true);
                var lost = exports.submit(new SubmitExportCommand(user, publication.templateId(), "CSV", Map.of(), "lost-exchange-export"));
                await().atMost(EXPORT_WAIT).untilAsserted(() ->
                        assertThat(worker.findById(lost.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.WAITING_RETRY));
                var lostWrite = writeEvidence(jdbc, lost.jobId());
                assertThat(lostWrite).containsEntry("wire_result", "UNKNOWN").containsEntry("ownership", "UNADOPTED")
                        .containsEntry("requested_execution_reference", "exchange-export:job:" + lost.jobId() + ":attempt:1");
                assertThat(peer.connections()).as("one request even when the result is lost").isEqualTo(2);
                var due = Timestamp.from(app.getBean(Clock.class).instant().minusSeconds(1));
                jdbc.update("update async_job set next_run_at=? where job_id=?", due, lost.jobId());
                await().atMost(EXPORT_WAIT).untilAsserted(() -> {
                    worker.runById(lost.jobId());
                    var retry = worker.findById(lost.jobId()).orElseThrow();
                    assertThat(retry.attempts()).isEqualTo(2);
                    assertThat(retry.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                });
                assertThat(writeEvidence(jdbc, lost.jobId())).isEqualTo(lostWrite);
                assertThat(peer.connections()).as("no second PUT for UNKNOWN").isEqualTo(2);

                var workbook = publishWorkbook(app, user, publication.queryVersionId());
                var signed = new AtomicReference<PresignedAccessResponse>();
                var checkingTemplate = new ThreadLocal<Boolean>();
                doAnswer(call -> {
                    FileStorageOperation operation = call.getArgument(0);
                    if (Boolean.TRUE.equals(checkingTemplate.get())) return call.callRealMethod();
                    var proof = (DataExchangeExportStorageProof.Template) operation.systemProof();
                    var wrongPurpose = StorageOperationFixture.copy(operation, FileStorageOperation.Action.SIGN_ACCESS,
                            operation.execution(), proof, "wrong-purpose");
                    var wrongBinding = StorageOperationFixture.copy(operation, FileStorageOperation.Action.SIGN_ACCESS,
                            operation.execution(), new DataExchangeExportStorageProof.Template(proof.attempt(),
                                    proof.fileCode(), proof.bindingId() + 1), operation.internalPurpose());
                    checkingTemplate.set(true);
                    try {
                        for (var denied : List.of(wrongPurpose, wrongBinding)) {
                            assertThatThrownBy(() -> nativePort.createPresignedAccess(denied, call.getArgument(1)))
                                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                        }
                    } finally {
                        checkingTemplate.remove();
                    }
                    var response = (PresignedAccessResponse) call.callRealMethod();
                    signed.set(response);
                    return response;
                }).when(nativePort).createPresignedAccess(any(FileStorageOperation.class), any(PresignedAccessRequest.class));
                int beforeTemplateExport = peer.connections();
                var filled = exports.submit(new SubmitExportCommand(user, workbook, "XLSX", Map.of(), "workbook-exchange-export"));
                await().atMost(EXPORT_WAIT).untilAsserted(() -> {
                    var filledJob = worker.findById(filled.jobId()).orElseThrow();
                    assertThat(filledJob.status()).as("template export status (%s)", filledJob.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                    assertThat(signed.get().expiresAt()).isBeforeOrEqualTo(filledJob.timeoutAt());
                });
                assertThat(peer.connections()).as("one exact template GET and one result PUT").isEqualTo(beforeTemplateExport + 2);
                assertThat(jdbc.queryForObject("""
                        select count(*) from credential_use_log where credential_id=? and admission_phase='DISPATCH_ADMITTED'
                          and execution_reference=?
                        """, Long.class, storage.id(),
                        "exchange-export:job:" + filled.jobId() + ":attempt:1")).isEqualTo(2L);

                SoftAssertions.assertSoftly(checks -> {
                    for (MetadataScope scope : List.of(MetadataScope.TENANT, MetadataScope.APP)) {
                        var ordinary = publishTemplate(app, database, user, scope, false);
                        rejectPendingSourceChange(app, user, ordinary, scope, peer, checks);
                    }
                });

                verifyAcceptanceBoundary(app, user, job, lost.jobId(), peer);
            }
        }
    }

    private static void verifyAcceptanceBoundary(ConfigurableApplicationContext app, SecurityContext user, AsyncJob submitted,
            Long unknownJobId, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var storage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        doCallRealMethod().when(storage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        var jdbc = app.getBean(JdbcTemplate.class);
        var jobs = app.getBean(AsyncJobRepository.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var clock = app.getBean(Clock.class);
        var failed = historicalCopy(submitted, user, clock, "historical-generic-failed");
        var timedOut = historicalCopy(submitted, user, clock, "historical-generic-timeout");
        var terminalAt = Timestamp.from(clock.instant().minus(Duration.ofDays(1)));
        new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(ignored -> {
            jobs.insert(failed);
            jobs.insert(timedOut);
            jdbc.update("""
                    update async_job set status=case when job_id=? then 'FAILED' else 'TIMEOUT' end,
                        finished_at=?,last_error='historical fixture'
                    where tenant_id=? and source_app_id=? and job_id in (?,?)
                    """, failed.jobId(), terminalAt, user.tenantId(), user.appId(), failed.jobId(), timedOut.jobId());
        });

        int before = peer.connections();
        try (var http = HttpClient.newHttpClient()) {
            String token = "Bearer " + app.getBean(AuthTokenService.class).issueToken(user).accessToken();
            int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
            var results = Map.of(
                    failed.jobId(), request(http, port, token, "POST", "/api/v1/async-jobs/" + failed.jobId() + "/retry"),
                    timedOut.jobId(), request(http, port, token, "POST", "/api/v1/data-exchange/jobs/" + timedOut.jobId() + "/retry"));
            for (var entry : results.entrySet()) {
                if (entry.getValue() == 200) {
                    await().atMost(Duration.ofSeconds(12)).until(() ->
                            worker.findById(entry.getKey()).orElseThrow().status() == AsyncJobStatus.SUCCEEDED);
                }
            }
            assertThat(request(http, port, token, "GET", "/api/v1/async-jobs/" + failed.jobId())).isEqualTo(200);
            assertThat(request(http, port, token, "GET", "/api/v1/data-exchange/jobs/" + timedOut.jobId())).isEqualTo(200);
            SoftAssertions.assertSoftly(checks -> {
                checks.assertThat(results).as("historical copied jobs are rejected through both retry APIs")
                        .containsEntry(failed.jobId(), 409).containsEntry(timedOut.jobId(), 409);
                checks.assertThat(worker.findById(failed.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
                checks.assertThat(worker.findById(timedOut.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.TIMEOUT);
                checks.assertThat(peer.connections()).as("historical retries sent no native requests").isEqualTo(before);
            });

            var exports = app.getBean(DataExchangeExportApplicationService.class);
            Long templateId = Long.valueOf(submitted.bizId());
            var existing = exports.submit(new SubmitExportCommand(user, templateId, "CSV", Map.of(), failed.idempotencyKey()));
            assertThat(existing.jobId()).isEqualTo(failed.jobId());
            assertThat(receiptCount(jdbc, user, failed.jobId())).isZero();
            assertThat(receiptCount(jdbc, user, timedOut.jobId())).isZero();

            var forced = historicalCopy(submitted, user, clock, "historical-due-worker");
            new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(ignored -> {
                jobs.insert(forced);
                jdbc.update("update async_job set next_run_at=?,timeout_at=? where tenant_id=? and source_app_id=? and job_id=?",
                        Timestamp.from(clock.instant().minusSeconds(1)), Timestamp.from(clock.instant().plusSeconds(30)),
                        user.tenantId(), user.appId(), forced.jobId());
            });
            await().atMost(EXPORT_WAIT).untilAsserted(() -> {
                worker.runById(forced.jobId());
                var denied = worker.findById(forced.jobId()).orElseThrow();
                assertThat(denied.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
            });
            assertThat(receiptCount(jdbc, user, forced.jobId())).isZero();
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where consumer_type='FILE_STORAGE_TARGET'
                        and execution_reference=?
                    """, Long.class, "exchange-export:job:" + forced.jobId() + ":attempt:1")).isZero();
            assertThat(peer.connections()).as("direct worker claim cannot bypass owner acceptance").isEqualTo(before);
            assertThat(request(http, port, token, "POST", "/api/v1/data-exchange/jobs/" + forced.jobId() + "/cancel")).isEqualTo(200);
            assertThat(worker.findById(forced.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);

            verifyNewOwnerAcceptances(app, user, templateId, unknownJobId, peer, http, port, token);
        }
    }

    private static void verifyNewOwnerAcceptances(ConfigurableApplicationContext app, SecurityContext user, Long templateId,
            Long unknownJobId, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, HttpClient http,
            int port, String token) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var exports = app.getBean(DataExchangeExportApplicationService.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var control = app.getBean(AsyncJobControlService.class);
        var tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        var clock = app.getBean(Clock.class);
        int before = peer.connections();
        Long rolledBack = tx.execute(transaction -> {
            var job = exports.submit(new SubmitExportCommand(user, templateId, "CSV", Map.of(), "owner-rollback"));
            assertThat(receiptCount(jdbc, user, job.jobId())).isOne();
            transaction.setRollbackOnly();
            return job.jobId();
        });
        assertThat(worker.findById(rolledBack)).isEmpty();
        assertThat(receiptCount(jdbc, user, rolledBack)).isZero();
        assertThat(peer.connections()).as("rolled-back owner submission never dispatches").isEqualTo(before);

        Long raced;
        var command = new SubmitExportCommand(user, templateId, "CSV", Map.of(), "owner-concurrent");
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CyclicBarrier(2);
            Callable<Long> submit = () -> {
                start.await(5, TimeUnit.SECONDS);
                return exports.submit(command).jobId();
            };
            var one = threads.submit(submit);
            var two = threads.submit(submit);
            raced = one.get(10, TimeUnit.SECONDS);
            assertThat(two.get(10, TimeUnit.SECONDS)).isEqualTo(raced);
        }
        await().atMost(EXPORT_WAIT).untilAsserted(() ->
                assertThat(worker.findById(raced).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED));
        assertThat(receiptCount(jdbc, user, raced)).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from async_job where tenant_id=? and source_app_id=? and idempotency_key='owner-concurrent'
                """, Long.class, user.tenantId(), user.appId())).isOne();
        assertThat(jdbc.queryForMap("""
                select a.accepted_by,a.template_version_id, a.accepted_at=j.created_at as original_time
                from exchange_export_acceptance a join async_job j on j.job_id=a.job_id
                where a.tenant_id=? and a.source_app_id=? and a.job_id=?
                """, user.tenantId(), user.appId(), raced))
                .containsEntry("accepted_by", user.actor().actorId()).containsEntry("template_version_id", templateId)
                .containsEntry("original_time", true);
        assertThatThrownBy(() -> jdbc.update("update exchange_export_acceptance set accepted_by=accepted_by+1 where job_id=?", raced))
                .isInstanceOf(DataAccessException.class);
        assertThat(peer.connections()).isEqualTo(before + 1);

        Long retryable = tx.execute(ignored -> {
            var job = exports.submit(new SubmitExportCommand(user, templateId, "CSV", Map.of(), "owner-manual-retry"));
            jdbc.update("update async_job set status='FAILED',finished_at=now(),last_error='fixture' where job_id=?", job.jobId());
            return job.jobId();
        });
        assertThat(request(http, port, token, "POST", "/api/v1/data-exchange/jobs/" + retryable + "/retry")).isEqualTo(200);
        await().atMost(EXPORT_WAIT).untilAsserted(() ->
                assertThat(worker.findById(retryable).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED));
        assertThat(receiptCount(jdbc, user, retryable)).isOne();
        assertThat(peer.connections()).isEqualTo(before + 2);

        Long cancellable = tx.execute(ignored -> {
            var job = exports.submit(new SubmitExportCommand(user, templateId, "CSV", Map.of(), "owner-manual-cancel"));
            var deferred = clock.instant().plusSeconds(30);
            jdbc.update("update async_job set next_run_at=?,timeout_at=? where job_id=?", Timestamp.from(deferred),
                    Timestamp.from(deferred.plusSeconds(30)), job.jobId());
            return job.jobId();
        });
        assertThat(request(http, port, token, "POST", "/api/v1/async-jobs/" + cancellable + "/cancel")).isEqualTo(200);
        assertThat(request(http, port, token, "GET", "/api/v1/async-jobs/" + cancellable)).isEqualTo(200);
        assertThat(request(http, port, token, "GET", "/api/v1/data-exchange/jobs/" + cancellable)).isEqualTo(200);
        assertThat(worker.findById(cancellable).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(receiptCount(jdbc, user, cancellable)).isOne();
        assertThat(control.deleteTerminal(user.tenantId(), user.appId(), cancellable)).isTrue();
        assertThat(receiptCount(jdbc, user, cancellable)).isZero();
        assertThat(receiptCount(jdbc, user, retryable)).isOne();

        assertThat(request(http, port, token, "POST", "/api/v1/async-jobs/" + unknownJobId + "/cancel")).isEqualTo(200);
        assertThatThrownBy(() -> control.deleteTerminal(user.tenantId(), user.appId(), unknownJobId))
                .isInstanceOfSatisfying(DataExchangeJobException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("EXCHANGE_EXPORT_FILE_RETAINED"));
        assertThat(receiptCount(jdbc, user, unknownJobId)).isOne();
        assertThat(writeEvidence(jdbc, unknownJobId)).containsEntry("wire_result", "UNKNOWN");

        var retention = app.getBean(DataExchangeRetentionContributor.class);
        var now = clock.instant();
        var context = new RetentionCleanupContext(user.tenantId(), user.appId(), MybatisPlusIdGenerator.nextId(), now,
                now, false, RetentionResourceScope.APP);
        var result = tx.execute(ignored -> retention.apply(context, RetentionAction.DELETE, List.of(retryable)));
        assertThat(result.deletedCount()).isZero();
        assertThat(worker.findById(retryable)).isPresent();
        assertThat(receiptCount(jdbc, user, retryable)).isOne();
        assertThat(jdbc.queryForMap("""
                select f.status, f.object_deletion_source_app_id, f.object_deleted_at
                from file_storage_write_obligation w join file_asset f on f.id=w.file_id and f.tenant_id=w.tenant_id
                where w.tenant_id=? and w.source_app_id=? and w.biz_type='async_job' and w.biz_id=? and w.biz_role='EXPORT_RESULT'
                """, user.tenantId(), user.appId(), retryable.toString()))
                .containsEntry("status", "DELETED").containsEntry("object_deletion_source_app_id", user.appId())
                .containsEntry("object_deleted_at", null);
        assertThat(peer.connections()).isEqualTo(before + 2);
    }

    private static Long receiptCount(JdbcTemplate jdbc, SecurityContext user, Long job) {
        return jdbc.queryForObject("""
                select count(*) from exchange_export_acceptance where tenant_id=? and source_app_id=? and job_id=?
                """, Long.class, user.tenantId(), user.appId(), job);
    }

    private static AsyncJob historicalCopy(AsyncJob submitted, SecurityContext user, Clock clock, String idempotency) {
        return AsyncJob.create(new SubmitAsyncJobCommand(user.tenantId(), user.appId(), submitted.jobType(),
                submitted.bizType(), submitted.bizId(), submitted.payload(), 3, idempotency, submitted.triggerMode(), 0,
                Duration.ofSeconds(30)), MybatisPlusIdGenerator.nextId(),
                new AsyncJobRequester(user.actor().actorType(), user.actor().actorId()), user.traceId(),
                clock.instant().minus(Duration.ofDays(2)));
    }

    private static int request(HttpClient http, int port, String token, String method, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", token).timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static void rejectMismatchedOperations(ConfigurableApplicationContext app, FileStorageOperation original, long secondApp) {
        var proof = (DataExchangeExportStorageProof.Result) original.systemProof();
        var attempt = proof.attempt();
        var foreign = new ExportFileAttempt(attempt.tenantId(), secondApp, attempt.jobId(), attempt.physicalAttempt(),
                attempt.startedAt(), attempt.requester(), attempt.payload());
        var foreignExecution = Execution.system(attempt.tenantId(), secondApp, foreign.executionReference());
        var wrongChecksum = new DataExchangeExportStorageProof.Result(attempt, proof.contentType(), proof.sizeBytes(), "0".repeat(64));
        var wrongAttempt = new ExportFileAttempt(attempt.tenantId(), attempt.appId(), attempt.jobId(), attempt.physicalAttempt(),
                attempt.startedAt().minusSeconds(1), attempt.requester(), attempt.payload());
        for (var invalid : List.of(
                StorageOperationFixture.copy(original, FileStorageOperation.Action.WRITE, original.execution(), null, original.internalPurpose()),
                StorageOperationFixture.copy(original, FileStorageOperation.Action.WRITE, original.execution(), proof, "wrong-purpose"),
                StorageOperationFixture.copy(original, FileStorageOperation.Action.READ, original.execution(), proof, original.internalPurpose()),
                StorageOperationFixture.copy(original, FileStorageOperation.Action.WRITE, original.execution(), wrongChecksum, original.internalPurpose()),
                StorageOperationFixture.copy(original, FileStorageOperation.Action.WRITE, original.execution(),
                        new DataExchangeExportStorageProof.Result(wrongAttempt, proof.contentType(), proof.sizeBytes(), proof.checksumSha256()),
                        original.internalPurpose()),
                StorageOperationFixture.copy(original, FileStorageOperation.Action.WRITE, foreignExecution,
                        new DataExchangeExportStorageProof.Result(foreign, proof.contentType(), proof.sizeBytes(), proof.checksumSha256()),
                        original.internalPurpose()))) {
            assertThatThrownBy(() -> app.getBean(ManagedStorageCredentials.class).authorize(
                    app.getBean(StorageExecutionAuthority.class).resolve(invalid), invalid, original.target()))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        }
    }

    private static void rejectChangedJobAfterAdmission(ConfigurableApplicationContext app, FileStorageOperation operation, Long queryId) {
        var managed = app.getBean(ManagedStorageCredentials.class);
        var authority = app.getBean(StorageExecutionAuthority.class);
        var transactions = app.getBean(ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions.class);
        var jdbc = app.getBean(JdbcTemplate.class);
        var attempt = ((DataExchangeExportStorageProof.Result) operation.systemProof()).attempt();
        long job = attempt.jobId();
        var before = jdbc.queryForMap("select timeout_at, attempts from async_job where job_id=?", job);
        for (var change : List.of(
                "cancellation_requested_at=now()",
                "timeout_at=now()-interval '1 second'",
                "attempts=attempts+1")) {
            try {
                rejectAfterAdmission(managed, authority, transactions, operation, change,
                        () -> jdbc.update("update async_job set " + change + " where job_id=?", job));
            } finally {
                jdbc.update("update async_job set cancellation_requested_at=null, timeout_at=?, attempts=? where job_id=?",
                        before.get("timeout_at"), before.get("attempts"), job);
            }
        }
        Long stateVersion = jdbc.queryForObject("select state_version from exchange_query where app_id=? and id=?",
                Long.class, attempt.appId(), queryId);
        try {
            rejectAfterAdmission(managed, authority, transactions, operation, "query state advanced",
                    () -> jdbc.update("update exchange_query set state_version=state_version+1 where app_id=? and id=?",
                            attempt.appId(), queryId));
        } finally {
            jdbc.update("update exchange_query set state_version=? where app_id=? and id=?", stateVersion, attempt.appId(), queryId);
        }
    }

    private static void rejectAfterAdmission(ManagedStorageCredentials managed, StorageExecutionAuthority authority,
            ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions transactions, FileStorageOperation operation,
            String reason, Runnable invalidate) {
        var lease = managed.authorize(authority.resolve(operation), operation, operation.target());
        transactions.afterRequired.set(invalidate);
        try {
            assertThatThrownBy(() -> lease.withAws((id, secret, token, validity) -> {
                throw new AssertionError("Stale export must never reach native material callback");
            })).as(reason).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        } finally {
            transactions.afterRequired.remove();
        }
    }

    private static void rejectPendingSourceChange(ConfigurableApplicationContext app, SecurityContext user,
            PublishedFixture publication, MetadataScope scope, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer,
            SoftAssertions checks) {
        var query = app.getBean(PublishedExchangeQueryReadService.class);
        assertThat(query.resolveExecutionStamp(user, publication.queryVersionId()).configRevisionId()).isNull();
        var sources = app.getBean(DataSourceApplicationService.class);
        var jdbc = app.getBean(JdbcTemplate.class);
        var transactions = app.getBean(ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions.class);
        var storage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var exports = app.getBean(DataExchangeExportApplicationService.class);
        var worker = app.getBean(AsyncJobWorker.class);
        doCallRealMethod().when(storage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        int beforeValid = peer.connections();
        Long allowed = exports.submit(new SubmitExportCommand(user, publication.templateId(), "CSV", Map.of(),
                "authorized-ordinary-export-" + scope)).jobId();
        await().atMost(EXPORT_WAIT).untilAsserted(() -> {
            var job = worker.findById(allowed).orElseThrow();
            assertThat(job.status()).as("%s ordinary export (%s)", scope, job.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        });
        assertThat(peer.connections()).as("%s authorized ordinary result PUT", scope).isEqualTo(beforeValid + 1);

        var storageAdmitted = new CountDownLatch(1);
        var mutationReady = new CountDownLatch(1);
        var releaseMutation = new CountDownLatch(1);
        var putReturned = new CountDownLatch(1);
        var mutatorPid = new AtomicReference<Integer>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var change = threads.submit(() -> new TransactionTemplate(app.getBean(PlatformTransactionManager.class))
                    .executeWithoutResult(ignored -> {
                        awaitLatch(storageAdmitted);
                        mutatorPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                        if (scope == MetadataScope.TENANT) sources.setEnabled(user, publication.dataSourceId(), false);
                        else sources.revokePlatformDataSource(user, publication.dataSourceId(), user.tenantId());
                        mutationReady.countDown();
                        awaitLatch(releaseMutation);
                    }));
            doAnswer(call -> {
                transactions.afterRequired.set(() -> {
                    storageAdmitted.countDown();
                    awaitLatch(mutationReady);
                });
                try {
                    return call.callRealMethod();
                } finally {
                    transactions.afterRequired.remove();
                    putReturned.countDown();
                }
            }).when(storage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));

            int before = peer.connections();
            Long job = exports.submit(new SubmitExportCommand(user, publication.templateId(), "CSV", Map.of(),
                    "ordinary-export-" + scope)).jobId();
            boolean blocked;
            try {
                await().atMost(Duration.ofSeconds(12)).until(() -> putReturned.getCount() == 0
                        || mutatorPid.get() != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                                select exists(select 1 from pg_stat_activity where ? = any(pg_blocking_pids(pid)))
                                """, Boolean.class, mutatorPid.get())));
                blocked = putReturned.getCount() != 0;
            } finally {
                storageAdmitted.countDown();
                releaseMutation.countDown();
            }
            try {
                change.get(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new IllegalStateException("Source mutation did not commit", failure);
            }
            await().atMost(Duration.ofSeconds(8)).until(() -> worker.findById(job).orElseThrow().status() != AsyncJobStatus.RUNNING);
            checks.assertThat(blocked).as("%s final dispatch waited for the uncommitted source change", scope).isTrue();
            checks.assertThat(worker.findById(job).orElseThrow().status()).as("%s export after source changed", scope)
                    .isEqualTo(AsyncJobStatus.WAITING_RETRY);
            checks.assertThat(peer.connections()).as("%s native requests after rejected source change", scope).isEqualTo(before);
            checks.assertThat(writeEvidence(jdbc, job)).as("%s prewire intent", scope)
                    .containsEntry("wire_result", "NONE").containsEntry("ownership", "UNADOPTED")
                    .containsEntry("wire_started_at", null);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(15, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while coordinating source change", interrupted);
        }
    }

    private static PublishedFixture publishTemplate(ConfigurableApplicationContext app, PostgreSQLContainer database,
            SecurityContext user, MetadataScope scope, boolean fixed) {
        String code = "export-storage-" + (fixed ? "fixed" : scope.name().toLowerCase(java.util.Locale.ROOT));
        var credentialScope = scope == MetadataScope.APP ? CredentialScope.app(user.appId())
                : new CredentialScope(user.appId(), user.tenantId());
        var credentials = app.getBean(CredentialManagementService.class);
        var jdbcCredential = credentials.create(user, new CreateCredentialCommand(credentialScope,
                code, "Export data source", new CredentialMaterial.UsernamePassword(
                        database.getUsername(), database.getPassword()), null));
        var sources = app.getBean(DataSourceApplicationService.class);
        var source = sources.create(user, new DataSourceApplicationService.CreateDataSourceCommand(code, scope));
        if (scope == MetadataScope.APP) sources.grantPlatformDataSource(user, source.dataSourceId(), user.tenantId());
        String connection = new JsonMapper().writeValueAsString(Map.of("host", database.getHost(), "port", database.getMappedPort(5432),
                "database", database.getDatabaseName(), "sslMode", "DISABLE"));
        var data = sources.createDraft(user, source.dataSourceId(), new DataSourceApplicationService.CreateDataSourceDraft(
                "POSTGRESQL", CredentialMode.MANAGED, null, null, connection,
                "{\"schemas\":[\"public\"],\"tables\":[\"public.export_storage_fixture\"]}", TenantIsolationMode.SQL_GUARD), jdbcCredential.id());
        var approvals = app.getBean(ExchangeApprovalService.class);
        approvals.submit(user, ExchangeResourceType.DATA_SOURCE, data.versionId());
        approvals.approve(user, ExchangeResourceType.DATA_SOURCE, data.versionId());
        Long revision = fixed ? app.getBean(DataSourceConfigurationRevisionService.class).capture(user, data.versionId()) : null;

        var queries = app.getBean(ExchangeQueryApplicationService.class);
        var query = queries.create(user, new ExchangeQueryApplicationService.CreateQueryCommand(code, scope));
        var version = queries.createDraft(user, query.queryId(), new ExchangeQueryApplicationService.CreateQueryDraft("""
                select f.id as id from public.export_storage_fixture f where f.tenant_id=:__tenantId
                    and f.source_app_id=:__appId and :__allScope=true order by f.id
                """, QueryDataScope.TENANT, data.versionId(), "{\"type\":\"object\"}",
                "[{\"name\":\"id\",\"type\":\"integer\"}]", 100, 20,
                new ExchangeQueryApplicationService.SecurityScopeContractDefinition("bi:dataset", 1,
                        QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL), List.of("public.export_storage_fixture"),
                        Set.of(), "first-phase-v1", null), revision));
        approvals.submit(user, ExchangeResourceType.QUERY, version.versionId());
        approvals.approve(user, ExchangeResourceType.QUERY, version.versionId());
        var templates = app.getBean(ExchangeTemplateApplicationService.class);
        var template = templates.create(user, new ExchangeTemplateApplicationService.CreateTemplateCommand(
                code, ExchangeDirection.EXPORT, scope));
        var exportVersion = templates.createDraft(user, template.templateId(), new ExchangeTemplateApplicationService.CreateTemplateDraft(
                ExchangeProcessingMode.DIRECT_WRITE, null, version.versionId(), null, null, null,
                "{\"headers\":[\"id\"]}", 10, 30));
        approvals.submit(user, ExchangeResourceType.TEMPLATE, exportVersion.versionId());
        approvals.approve(user, ExchangeResourceType.TEMPLATE, exportVersion.versionId());
        return new PublishedFixture(exportVersion.versionId(), query.queryId(), version.versionId(), source.dataSourceId());
    }

    private static Map<String, Object> writeEvidence(JdbcTemplate jdbc, long job) {
        return jdbc.queryForMap("""
                select id, object_key, dispatch_token, wire_started_at, wire_result, ownership, requested_execution_reference, idempotency_key
                from file_storage_write_obligation where biz_type='async_job' and biz_id=? and biz_role='EXPORT_RESULT'
                """, Long.toString(job));
    }

    /** Seed a frozen workbook to exercise runtime signing independently of the template publishing owner. */
    private static Long publishWorkbook(ConfigurableApplicationContext app, SecurityContext user, Long queryVersion) throws Exception {
        var templates = app.getBean(ExchangeTemplateApplicationService.class);
        var parent = templates.create(user, new ExchangeTemplateApplicationService.CreateTemplateCommand(
                "export-workbook", ExchangeDirection.EXPORT, MetadataScope.APP));
        long versionId = MybatisPlusIdGenerator.nextId();
        byte[] content;
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            workbook.createSheet("Rows").createRow(0).createCell(0).setCellValue("id");
            workbook.write(output);
            content = output.toByteArray();
        }
        var asset = app.getBean(FileApplicationService.class).directUpload(new DirectFileUploadCommand(user, "rows.xlsx",
                SpreadsheetFormat.XLSX.contentType(), (long) content.length, null, "EXCHANGE_TEMPLATE_SOURCE",
                "exchange_template_version", Long.toString(versionId), "EXCHANGE_TEMPLATE_SOURCE", FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL, "fixture-source-" + versionId, new ByteArrayInputStream(content)));
        var version = ExchangeTemplateVersion.publishedCode(versionId, parent.templateId(), 1, ExchangeProcessingMode.TEMPLATE_FILL,
                asset.fileCode(), queryVersion, null, null, null, "{\"sheetName\":\"Rows\",\"headers\":[\"id\"]}",
                10, 30, Instant.now(), CodeVersionExecution.system("exchange-storage-test-published-workbook"));
        var repository = app.getBean(ExchangeTemplateRepository.class);
        new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
            repository.createPublishedCodeVersion(user.appId(), version);
            assertThat(repository.compareAndSetAppSharedCurrentPublishedVersion(user.appId(), parent.templateId(),
                    null, versionId, Instant.now())).isTrue();
        });
        return versionId;
    }

    private record PublishedFixture(Long templateId, Long queryId, Long queryVersionId, Long dataSourceId) { }

    private static SecurityContext session(ConfigurableApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        var user = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                app.getBean(AppContextResolver.class).requireAppContext(1L));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(user,
                RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return user.withSessionId(session.sessionId());
    }
}
