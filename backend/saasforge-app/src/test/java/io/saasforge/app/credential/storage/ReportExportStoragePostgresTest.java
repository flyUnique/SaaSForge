package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.file.application.CreateInternalArtifactCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactBindingPolicyRegistry;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.reporting.adapter.file.ReportExportStorageProof;
import io.saasforge.reporting.adapter.persistence.FileBackedReportSnapshotStore;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotBinding;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.export.ReportExportApplicationService;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportBusinessSnapshotAccessPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.business.ReportBusinessReference;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.junit.jupiter.api.Assertions.assertAll;

class ReportExportStoragePostgresTest {
    private static final String VALUE = "Owned Reporting workbook";
    private static final ReportBusinessReference BUSINESS = new ReportBusinessReference("REPORT_STORAGE_FIXTURE", 900L);

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ordinaryAndBusinessExportUseTheirActualJobAndFileOwner(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var minio = new OwnedMinioFixture();
                var peer = new NotificationStorageApplicationPostgresTest.CountingStoragePeer(URI.create(minio.endpoint()))) {
            database.start();
            var target = new Target(MybatisPlusIdGenerator.nextId(), "MINIO", minio.bucket(),
                    peer.endpoint(), "us-east-1", "us-east-1");
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class,
                    NotificationStorageApplicationPostgresTest.FixtureConfiguration.class, ReportFileFixture.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("storageFixture",
                            new NotificationStorageApplicationPostgresTest.StorageFixture(target)))
                    .web(WebApplicationType.SERVLET).run("--server.address=127.0.0.1", "--server.port=0",
                            "--spring.datasource.url=" + database.getJdbcUrl(),
                            "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(),
                            "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                            "--saasforge.reporting.runtime.maximum-concurrent-exports-per-tenant=8",
                            "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=report-storage-fixture",
                            "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Report-Storage",
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-test-verification-code-secret")) {
                var jdbc = app.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForObject("""
                        select count(*) from pg_constraint where contype='f' and connamespace='public'::regnamespace
                        """, Long.class)).isZero();
                var user = session(app);
                app.getBean(StorageWriteLifecycle.class).registerTarget(target,
                        Execution.platform(user.tenantId(), "report-storage-fixture-registration"));
                var storage = app.getBean(CredentialManagementService.class).create(user,
                        new CreateCredentialCommand(CredentialScope.global(), "report-storage", "Report artifact storage",
                                new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                app.getBean(ManagedStorageCredentials.class).bind(user, target.revisionId(), storage.id());

                Long snapshotId = createInlineSnapshot(app, user, "report-storage");
                var businessAccess = app.getBean(FixtureBusinessAccess.class);
                businessAccess.binding.set(new ReportBusinessSnapshotBinding(BUSINESS, user.appId(), user.tenantId(), snapshotId));
                var exports = app.getBean(ReportExportApplicationService.class);
                int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
                String token = app.getBean(AuthTokenService.class).issueToken(user).accessToken();
                try (var http = HttpClient.newHttpClient();
                     var reader = MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                             .credentials(minio.access(), minio.secret()).build()) {
                    var ordinaryPath = "/api/v1/report-snapshots/" + snapshotId + "/exports";
                    Long ordinaryId = submitOrdinary(http, app, port, token, ordinaryPath, "ordinary-report");
                    var businessCommand = new ReportExportApplicationService.SubmitReportExportCommand(
                            snapshotId, ReportExportFormat.XLSX, "business-report", BUSINESS);
                    Long businessId = exports.submit(user, businessCommand).id();
                    for (var entry : Map.of(ordinaryId, "REPORT_SNAPSHOT", businessId, "REPORT_EXPORT").entrySet()) {
                        var export = terminal(app, user, entry.getKey());
                        assertThat(export.status()).as("report export %s (%s)", entry.getValue(), export.errorCode())
                                .isEqualTo(ReportExportStatus.SUCCEEDED);
                        assertThat(export.requestedBy()).isEqualTo(user.actor().actorId());
                        assertStoredWorkbook(app, user, storage.id(), minio, reader, export, entry.getValue(), 1);
                    }
                    assertThat(submitOrdinary(http, app, port, token, ordinaryPath, "ordinary-report")).isEqualTo(ordinaryId);
                    assertThat(exports.submit(user, businessCommand).id()).isEqualTo(businessId);
                    var ordinary = exports.get(user, snapshotId, ordinaryId);
                    assertThat(ordinary.fileCode()).isNotBlank();
                    var detail = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ordinaryPath + "/" + ordinaryId))
                            .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
                    assertThat(detail.statusCode()).isEqualTo(200);
                    assertThat(app.getBean(ObjectMapper.class).readTree(detail.body()).path("data").path("fileCode").asText())
                            .isEqualTo(ordinary.fileCode());
                    assertThat(exports.getBusiness(user, BUSINESS, snapshotId, businessId).fileCode()).isNotBlank();
                    assertThat(peer.connections()).isEqualTo(2);
                    assertAll("review findings",
                            () -> assertNoRawRecovery(app, user, ordinary, terminal(app, user, businessId), peer),
                            () -> assertRollover(app, user, snapshotId, peer, false),
                            () -> assertRollover(app, user, snapshotId, peer, true),
                            () -> assertRollover(app, user, snapshotId, peer, false, false, true),
                            () -> assertLegacyAndGenericSubmission(app, user, snapshotId, port, token, http, peer));
                    assertOriginalUnknown(app, user, snapshotId, peer);
                    assertPreReservationDenials(app, user, snapshotId, peer);
                    assertAll("live deadlines and actual successor renders",
                            () -> assertRecoveryDeadline(app, user, snapshotId, peer),
                            () -> assertReservationDeadline(app, user, snapshotId, peer),
                            () -> assertUnstartedSuccessor(app, user, snapshotId, peer, ReportExportFormat.XLSX),
                            () -> assertUnstartedSuccessor(app, user, snapshotId, peer, ReportExportFormat.PDF));

                    Long externalId = createInlineSnapshot(app, user, "report-storage-external");
                    externalizeFixtureSnapshot(app, user, externalId);
                    int beforeExternal = peer.connections();
                    var checkedRead = verifySourceDenials(app, peer);
                    var external = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                            externalId, ReportExportFormat.XLSX, "external-report"));
                    var completed = terminal(app, user, external.id());
                    assertThat(completed.status()).as("file-backed report export (%s)", completed.errorCode())
                            .isEqualTo(ReportExportStatus.SUCCEEDED);
                    assertStoredWorkbook(app, user, storage.id(), minio, reader, completed, "REPORT_SNAPSHOT", 2);
                    assertThat(peer.connections()).as("one bounded source GET and one result PUT").isEqualTo(beforeExternal + 2);
                    assertThat(checkedRead.get(2, TimeUnit.SECONDS)).isNotNull();
                    assertFileBackedPdf(app, user, externalId, storage.id(), minio, reader, peer);
                }
            }
        }
    }

    private static Long createInlineSnapshot(ConfigurableApplicationContext app, SecurityContext user, String code) {
        var definitions = app.getBean(ReportDefinitionApplicationService.class);
        var cell = new ReportCellDefinition("fixture", new ReportCellPosition("sheet", 0, 0),
                ReportCellKind.VALUE, ReportValueType.TEXT, null, ReportScalar.text(VALUE), null,
                new ReportCellStyle(null, null, false, false, null, null, null, null, true));
        var definition = new ReportDefinitionPayload(1, VALUE, List.of(), List.of(),
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Report", List.of(cell), List.of(), List.of()))),
                List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
        var draft = definitions.create(user, new ReportDefinitionApplicationService.CreateReportCommand(
                code, VALUE, null, definition));
        var validated = definitions.validate(user, new ReportDefinitionApplicationService.ValidateReportCommand(
                draft.id(), draft.currentDraftVersionId(), 0));
        definitions.publish(user,
                new ReportDefinitionApplicationService.PublishReportCommand(draft.id(), validated.versionNo()));
        var executions = app.getBean(ReportExecutionApplicationService.class);
        var execution = executions.submit(user, new ReportExecutionApplicationService.SubmitReportCommand(
                draft.code(), null, Map.of(), code + "-input", ReportTriggerType.MANUAL));
        var worker = app.getBean(AsyncJobWorker.class);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var job = worker.findById(execution.asyncJobId()).orElseThrow();
            assertThat(job.status()).as("snapshot source execution (%s)", job.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        });
        var snapshot = app.getBean(ReportResultSnapshotRepository.class)
                .findByExecution(user.appId(), user.tenantId(), execution.id()).orElseThrow();
        assertThat(snapshot.storageType()).isEqualTo(ReportSnapshotStorageType.INLINE);
        return snapshot.id();
    }

    private static void assertLegacyAndGenericSubmission(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            int port, String token, HttpClient http, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var jobs = app.getBean(AsyncJobRepository.class);
        var exports = app.getBean(ReportExportRepository.class);
        var clock = app.getBean(Clock.class);
        var transactions = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        int before = peer.connections();
        Long exportId = MybatisPlusIdGenerator.nextId();
        var payload = Map.<String, Object>of("exportId", exportId.toString(), "snapshotId", snapshotId.toString(),
                "sourceAppCode", user.appCode());
        var attempts = new java.util.ArrayList<Integer>();
        for (var request : List.of(
                Map.of("jobType", "REPORT_EXPORT", "idempotencyKey", "generic-export-marker"),
                Map.of("jobType", "SYNTHETIC", "idempotencyKey", "report-export-generic-key"))) {
            var body = new java.util.LinkedHashMap<String, Object>(request);
            body.put("bizType", "report-export");
            body.put("bizId", exportId.toString());
            body.put("payload", Map.of("exportId", exportId.toString(), "snapshotId", snapshotId.toString(),
                    "sourceAppCode", user.appCode(), "storageProtocol", "REPORT_EXPORT_MANAGED_V1"));
            body.put("maxAttempts", 1);
            body.put("triggerMode", "THREAD");
            var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/async-jobs"))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(app.getBean(ObjectMapper.class).writeValueAsString(body))).build(),
                    HttpResponse.BodyHandlers.ofString());
            attempts.add(response.statusCode());
        }

        Long jobId = MybatisPlusIdGenerator.nextId();
        var now = clock.instant();
        var legacy = AsyncJob.create(new SubmitAsyncJobCommand(user.tenantId(), user.appId(), "REPORT_EXPORT",
                "report-export", exportId.toString(), payload, 3, "report-export-fixture-legacy", AsyncJobTriggerMode.THREAD,
                0, Duration.ofMinutes(5)), jobId, new AsyncJobRequester(PrincipalType.SYS_USER, user.actor().actorId()), "report-storage", now);
        transactions.executeWithoutResult(status -> {
            jobs.insert(legacy);
            exports.insert(ReportExport.queued(exportId, user.appId(), user.tenantId(), snapshotId, "fixture-legacy",
                    ReportExportFormat.XLSX, jobId, user.actor().actorId(), now));
        });
        var original = exports.findById(user.appId(), user.tenantId(), exportId).orElseThrow();
        assertThat(worker.runById(jobId)).isTrue();
        var first = worker.findById(jobId).orElseThrow();
        if (first.status() == AsyncJobStatus.FAILED) {
            app.getBean(AsyncJobControlService.class).retry(user.tenantId(), user.appId(), jobId);
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(worker.findById(jobId).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED));
        }
        assertAll("managed activation boundary",
                () -> assertThat(attempts).as("generic creation cannot use the report type or key prefix").containsExactly(404, 404),
                () -> assertThat(worker.findById(jobId).orElseThrow().payload()).isEqualTo(payload),
                () -> assertThat(exports.findById(user.appId(), user.tenantId(), exportId).orElseThrow()).isEqualTo(original),
                () -> assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation where idempotency_key=?",
                        Long.class, ReportExportStorageProof.writeKey(original))).isZero(),
                () -> assertThat(peer.connections()).isEqualTo(before));
    }

    private static void assertNoRawRecovery(ConfigurableApplicationContext app, SecurityContext user,
            ReportExport ordinary, ReportExport business, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) {
        int before = peer.connections();
        var artifacts = app.getBean(InternalArtifactApplicationService.class);
        var jdbc = app.getBean(JdbcTemplate.class);
        for (var export : List.of(ordinary, business)) {
            var stored = jdbc.queryForMap("select size_bytes,content_type,checksum_sha256 from file_asset where file_code=?",
                    export.fileCode());
            var raw = new CreateInternalArtifactCommand(user.tenantId(), ReportExportStorageProof.outputBinding(export),
                    (String) stored.get("content_type"), (Long) stored.get("size_bytes"), (String) stored.get("checksum_sha256"),
                    unreadableBody(), ReportExportStorageProof.writeKey(export), user.appContext(),
                    "report-export:job:" + export.asyncJobId());
            assertThatThrownBy(() -> artifacts.createDirectForExecution(raw)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        }
        assertThat(peer.connections()).isEqualTo(before);
    }

    private static InputStream unreadableBody() {
        return new InputStream() {
            @Override public int read() { throw new AssertionError("File authority must be checked before reading bytes"); }
        };
    }

    private static void assertPreReservationDenials(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var exports = app.getBean(ReportExportApplicationService.class);
        var artifacts = app.getBean(InternalArtifactApplicationService.class);
        var access = app.getBean(FixtureBusinessAccess.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var originalThread = Thread.currentThread();
        int before = peer.connections();
        access.backgroundCheck.set(() -> {
            if (Thread.currentThread() != originalThread) {
                entered.countDown();
                awaitFixture(release);
            }
        });
        try {
            var export = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                    snapshotId, ReportExportFormat.XLSX, "pre-reservation", BUSINESS));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var claim = ReportExportAttempt.from(worker.findById(export.asyncJobId()).orElseThrow());
            var secondApp = app.getBean(AppContextResolver.class).requireAppContext(870L);
            var wrongJob = new ReportExportAttempt(claim.sourceAppId(), claim.tenantId(), claim.jobId() + 1,
                    claim.exportId(), claim.snapshotId(), claim.sourceAppCode(), claim.requesterId(), claim.attempt(), claim.startedAt(), true);
            var wrongApp = new ReportExportAttempt(secondApp.appId(), claim.tenantId(), claim.jobId(), claim.exportId(),
                    claim.snapshotId(), secondApp.appCode(), claim.requesterId(), claim.attempt(), claim.startedAt(), true);
            var wrongRequester = new ReportExportAttempt(claim.sourceAppId(), claim.tenantId(), claim.jobId(), claim.exportId(),
                    claim.snapshotId(), claim.sourceAppCode(), claim.requesterId() + 1, claim.attempt(), claim.startedAt(), true);
            byte[] bytes = "same exact File intent".getBytes(StandardCharsets.UTF_8);
            var raw = new CreateInternalArtifactCommand(user.tenantId(), ReportExportStorageProof.outputBinding(export),
                    ReportExportStorageProof.contentType(export.format()), bytes.length, Sha256Digests.bytes(bytes),
                    unreadableBody(), ReportExportStorageProof.writeKey(export), user.appContext(), claim.executionReference());
            assertThatThrownBy(() -> artifacts.createDirectForExecution(raw)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            var wrongRole = new CreateInternalArtifactCommand(user.tenantId(),
                    new ExpectedFileBinding("REPORT_SNAPSHOT", snapshotId.toString(), "PAYLOAD"),
                    raw.contentType(), raw.sizeBytes(), raw.checksumSha256(), unreadableBody(), raw.idempotencyKey(),
                    user.appContext(), raw.executionReference());
            assertThatThrownBy(() -> artifacts.createDirectForExecution(wrongRole)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            for (var forged : List.of(wrongJob, wrongApp, wrongRequester)) {
                var forgedApp = forged == wrongApp ? secondApp : user.appContext();
                assertThatThrownBy(() -> artifacts.createDirectForExecution(
                        outputCommand(export, forged, forgedApp, bytes, unreadableBody())))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            }
            assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation where idempotency_key=?",
                    Long.class, ReportExportStorageProof.writeKey(export))).isZero();
            assertThat(peer.connections()).isEqualTo(before);

            // Invalidate the otherwise legitimate claim during body materialization. The reservation must recheck it.
            var readAfterAuthority = new AtomicBoolean();
            var body = new ByteArrayInputStream(bytes) {
                @Override public synchronized int read(byte[] target, int offset, int length) {
                    if (readAfterAuthority.compareAndSet(false, true)) {
                        CompletableFuture.runAsync(() -> expireFirstAttempt(jdbc, worker, export)).join();
                    }
                    return super.read(target, offset, length);
                }
            };
            assertThatThrownBy(() -> artifacts.createDirectForExecution(outputCommand(export, claim, user.appContext(), bytes, body)))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(readAfterAuthority).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation where idempotency_key=?",
                    Long.class, ReportExportStorageProof.writeKey(export))).isZero();
            assertThat(peer.connections()).isEqualTo(before);
            app.getBean(AsyncJobControlService.class).retry(user.tenantId(), user.appId(), export.asyncJobId());
            release.countDown();
            assertThat(terminal(app, user, export.id()).status()).isEqualTo(ReportExportStatus.SUCCEEDED);
            assertThat(peer.connections()).isEqualTo(before + 1);
        } finally {
            access.backgroundCheck.set(() -> {});
            release.countDown();
        }
    }

    private static void assertUnstartedSuccessor(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, ReportExportFormat format) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var exports = app.getBean(ReportExportApplicationService.class);
        var nativeStorage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var access = app.getBean(FixtureBusinessAccess.class);
        var oldAtHandoff = new CountDownLatch(1);
        var releaseOld = new CountDownLatch(1);
        var oldRejected = new CompletableFuture<Throwable>();
        var successorEntered = new CountDownLatch(1);
        var releaseSuccessor = new CountDownLatch(1);
        var originalWorker = new AtomicReference<Thread>();
        var mainThread = Thread.currentThread();
        int before = peer.connections();
        doAnswer(call -> {
            var operation = call.getArgument(0, FileStorageOperation.class);
            var proof = (ReportExportStorageProof.Output) operation.systemProof();
            if (proof.attempt().attempt() != 1) return call.callRealMethod();
            originalWorker.set(Thread.currentThread());
            oldAtHandoff.countDown();
            awaitFixture(releaseOld);
            try {
                var result = call.callRealMethod();
                oldRejected.complete(new AssertionError("old attempt reached native handoff"));
                return result;
            } catch (RuntimeException denied) {
                oldRejected.complete(denied);
                throw denied;
            }
        }).when(nativeStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        try {
            var export = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                    snapshotId, format, "rollover-before-handoff-" + format.name(), BUSINESS));
            assertThat(oldAtHandoff.await(15, TimeUnit.SECONDS)).isTrue();
            var unstarted = writeEvidence(jdbc, export);
            assertThat(unstarted).containsEntry("wire_result", "NONE").containsEntry("wire_started_at", null);
            assertThat(unstarted.get("dispatch_token")).isNotNull();
            assertThat(peer.connections()).isEqualTo(before);
            access.backgroundCheck.set(() -> {
                if (Thread.currentThread() == mainThread || Thread.currentThread() == originalWorker.get()) return;
                successorEntered.countDown();
                awaitFixture(releaseSuccessor);
            });
            // Cross both POI creation timestamp and ZIP timestamp granularity between the real renders.
            Thread.sleep(Duration.ofMillis(2500));
            expireFirstAttempt(jdbc, worker, export);
            app.getBean(AsyncJobControlService.class).retry(user.tenantId(), user.appId(), export.asyncJobId());
            assertThat(successorEntered.await(10, TimeUnit.SECONDS)).isTrue();
            var successor = ReportExportAttempt.from(worker.findById(export.asyncJobId()).orElseThrow());
            assertThat(successor.attempt()).isEqualTo(2);
            releaseOld.countDown();
            assertThat(oldRejected.get(10, TimeUnit.SECONDS)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            await().atMost(Duration.ofSeconds(5)).until(() -> Arrays.stream(originalWorker.get().getStackTrace())
                    .noneMatch(frame -> frame.getClassName().equals(AsyncJobWorker.class.getName())));
            assertThat(writeEvidence(jdbc, export)).isEqualTo(unstarted);
            assertThat(peer.connections()).isEqualTo(before);

            releaseSuccessor.countDown();
            var completed = terminal(app, user, export.id());
            assertThat(completed.status()).as("actual successor rerenders %s under the original token (%s)", format, completed.errorCode())
                    .isEqualTo(ReportExportStatus.SUCCEEDED);
            assertThat(completed.fileCode()).isNotBlank();
            var adopted = writeEvidence(jdbc, export);
            for (String field : List.of("id", "object_key", "dispatch_token", "dispatch_deadline", "admitted_at",
                    "content_type", "size_bytes", "checksum_sha256")) {
                assertThat(adopted.get(field)).as(field).isEqualTo(unstarted.get(field));
            }
            assertThat(adopted).containsEntry("wire_result", "RETURNED").containsEntry("ownership", "ADOPTED")
                    .containsEntry("drain_evidence", "ORIGINAL_PUT_RESPONSE");
            assertThat(adopted.get("wire_started_at")).isNotNull();
            assertThat(peer.connections()).isEqualTo(before + 1);
        } finally {
            access.backgroundCheck.set(() -> {});
            releaseOld.countDown();
            releaseSuccessor.countDown();
            doCallRealMethod().when(nativeStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        }
    }

    private static void awaitFixture(CountDownLatch release) {
        try {
            if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("fixture timed out");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    private static CreateInternalArtifactCommand outputCommand(ReportExport export, ReportExportAttempt attempt,
            AppContext app, byte[] bytes, InputStream body) {
        String type = ReportExportStorageProof.contentType(export.format());
        String digest = Sha256Digests.bytes(bytes);
        return new CreateInternalArtifactCommand(export.tenantId(), ReportExportStorageProof.outputBinding(export),
                type, bytes.length, digest, body, ReportExportStorageProof.writeKey(export), app, attempt.executionReference(),
                new ReportExportStorageProof.Output(attempt, type, bytes.length, digest), ReportExportStorageProof.OUTPUT_PURPOSE);
    }

    private static void expireFirstAttempt(JdbcTemplate jdbc, AsyncJobWorker worker, ReportExport export) {
        assertThat(jdbc.update("""
                update async_job set next_run_at=now()-interval '5 minutes',timeout_at=now()-interval '1 second'
                where job_id=? and attempts=1 and status='RUNNING'
                """, export.asyncJobId())).isOne();
        assertThat(worker.expireRunningJobs(1)).isOne();
        assertThat(worker.findById(export.asyncJobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.TIMEOUT);
    }

    private static void assertRecoveryDeadline(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        assertRollover(app, user, snapshotId, peer, false, true);
    }

    private static void assertReservationDeadline(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var exports = app.getBean(ReportExportApplicationService.class);
        var artifacts = app.getBean(InternalArtifactApplicationService.class);
        var access = app.getBean(FixtureBusinessAccess.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var originalWorker = new AtomicReference<Thread>();
        int before = peer.connections();
        access.backgroundCheck.set(() -> {
            if (entered.getCount() != 0) originalWorker.compareAndSet(null, Thread.currentThread());
            if (originalWorker.get() != Thread.currentThread()) return;
            entered.countDown();
            awaitFixture(release);
        });
        try {
            var export = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                    snapshotId, ReportExportFormat.XLSX, "deadline-during-reservation", BUSINESS));
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            var claim = ReportExportAttempt.from(worker.findById(export.asyncJobId()).orElseThrow());
            byte[] bytes = "reservation waits for real PostgreSQL".getBytes(StandardCharsets.UTF_8);
            var command = outputCommand(export, claim, user.appContext(), bytes, new ByteArrayInputStream(bytes));
            var denial = runPastDeadline(app, jdbc, export,
                    () -> jdbc.execute("lock table file_storage_write_obligation in share mode"),
                    () -> artifacts.createDirectForExecution(command));
            assertAll("expired reservation",
                    () -> assertThat(denial).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED"),
                    () -> assertThat(jdbc.queryForObject(
                            "select count(*) from file_storage_write_obligation where idempotency_key=?", Long.class,
                            ReportExportStorageProof.writeKey(export))).isZero(),
                    () -> assertThat(peer.connections()).isEqualTo(before));
        } finally {
            access.backgroundCheck.set(() -> {});
            release.countDown();
        }
    }

    private static Throwable runPastDeadline(ConfigurableApplicationContext app, JdbcTemplate jdbc, ReportExport export,
            Runnable acquireBlocker, Runnable operation) throws Exception {
        assertThat(jdbc.update("""
                update async_job set timeout_at=clock_timestamp()+interval '3 seconds'
                where job_id=? and status='RUNNING'
                """, export.asyncJobId())).isOne();
        var transactions = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        var waiting = transactions.execute(status -> {
            var blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
            acquireBlocker.run();
            var result = CompletableFuture.runAsync(operation);
            await().atMost(Duration.ofSeconds(2)).until(() -> jdbc.queryForObject("""
                    select exists(select from pg_stat_activity where ?=any(pg_blocking_pids(pid)))
                    """, Boolean.class, blocker));
            assertThat(jdbc.queryForObject("select timeout_at>clock_timestamp() from async_job where job_id=?",
                    Boolean.class, export.asyncJobId())).as("operation blocked while its Job deadline was live").isTrue();
            await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.queryForObject(
                    "select timeout_at<clock_timestamp() from async_job where job_id=?", Boolean.class, export.asyncJobId()));
            return result;
        });
        return waiting.handle((ignored, failure) -> failure == null ? null : failure.getCause()).get(10, TimeUnit.SECONDS);
    }

    private static void assertRollover(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, boolean unknown) throws Exception {
        assertRollover(app, user, snapshotId, peer, unknown, false);
    }

    private static void assertRollover(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, boolean unknown, boolean expireRecovery) throws Exception {
        assertRollover(app, user, snapshotId, peer, unknown, expireRecovery, false);
    }

    private static void assertRollover(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, boolean unknown, boolean expireRecovery,
            boolean failOriginalFilePublish) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var exports = app.getBean(ReportExportApplicationService.class);
        var repository = app.getBean(ReportExportRepository.class);
        var nativeStorage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var access = app.getBean(FixtureBusinessAccess.class);
        var oldWireReturned = new CountDownLatch(1);
        var releaseOld = new CountDownLatch(1);
        var successorEntered = new CountDownLatch(1);
        var releaseSuccessor = new CountDownLatch(1);
        var oldAttempt = new AtomicReference<ReportExportAttempt>();
        var originalWorker = new AtomicReference<Thread>();
        var successorWorker = new AtomicReference<Thread>();
        int before = peer.connections();
        doAnswer(call -> {
            var operation = call.getArgument(0, FileStorageOperation.class);
            var output = (ReportExportStorageProof.Output) operation.systemProof();
            var result = call.callRealMethod();
            if (oldAttempt.compareAndSet(null, output.attempt())) {
                originalWorker.set(Thread.currentThread());
                oldWireReturned.countDown();
                if (!releaseOld.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("fixture did not release old PUT");
                if (unknown) throw new IllegalStateException("fixture lost original response");
            }
            return result;
        }).when(nativeStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        var command = new ReportExportApplicationService.SubmitReportExportCommand(
                snapshotId, ReportExportFormat.XLSX, failOriginalFilePublish ? "rollover-confirmed-unpublished"
                        : expireRecovery ? "deadline-during-recovery" : unknown ? "rollover-unknown" : "rollover-adopted", BUSINESS);
        try {
            var export = exports.submit(user, command);
            assertThat(oldWireReturned.await(15, TimeUnit.SECONDS)).isTrue();
            assertThat(peer.connections()).isEqualTo(before + 1);
            access.backgroundCheck.set(() -> {
                if (Thread.currentThread() == originalWorker.get()) return;
                successorWorker.compareAndSet(null, Thread.currentThread());
                if (Thread.currentThread() != successorWorker.get()) return;
                successorEntered.countDown();
                try {
                    if (!releaseSuccessor.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("fixture did not release successor");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
            });
            expireFirstAttempt(jdbc, worker, export);
            app.getBean(AsyncJobControlService.class).retry(user.tenantId(), user.appId(), export.asyncJobId());
            assertThat(successorEntered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(worker.findById(export.asyncJobId()).orElseThrow().attempts()).isEqualTo(2);
            if (failOriginalFilePublish) {
                jdbc.execute("""
                        create function fixture_reject_original_report_asset() returns trigger language plpgsql as $$
                        begin
                          if new.idempotency_key = '%s' then
                            raise exception using errcode='40001', message='controlled original File publication interruption';
                          end if;
                          return new;
                        end $$;
                        create trigger fixture_reject_original_report_asset before insert on file_asset
                        for each row execute function fixture_reject_original_report_asset()
                        """.formatted(ReportExportStorageProof.writeKey(export)));
            }
            releaseOld.countDown();

            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(writeEvidence(jdbc, export)).containsEntry("wire_result", unknown ? "UNKNOWN" : "RETURNED")
                            .containsEntry("ownership", unknown || failOriginalFilePublish ? "UNADOPTED" : "ADOPTED"));
            // The old handler finished by the time the physical result and its technical result can be observed.
            await().pollDelay(Duration.ofMillis(200)).atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                    assertThat(repository.findById(user.appId(), user.tenantId(), export.id()).orElseThrow().status())
                            .as("only the current attempt can publish ReportExport terminal state")
                            .isEqualTo(ReportExportStatus.RUNNING));
            var original = writeEvidence(jdbc, export);
            if (failOriginalFilePublish) {
                assertThat(jdbc.queryForObject("select count(*) from file_asset where idempotency_key=?",
                        Long.class, ReportExportStorageProof.writeKey(export))).isZero();
                jdbc.execute("drop trigger fixture_reject_original_report_asset on file_asset; "
                        + "drop function fixture_reject_original_report_asset()");
            }
            if (expireRecovery) {
                var claim = ReportExportAttempt.from(worker.findById(export.asyncJobId()).orElseThrow());
                var binding = ReportExportStorageProof.outputBinding(export);
                var intent = new DirectFileStorageAuthority.Intent(
                        Execution.system(user.tenantId(), user.appId(), claim.executionReference()), binding,
                        ReportExportStorageProof.writeKey(export), null, new ReportExportStorageProof.Recovery(claim),
                        ReportExportStorageProof.RECOVERY_PURPOSE);
                var artifacts = app.getBean(InternalArtifactApplicationService.class);
                var files = app.getBean(FileRepository.class);
                var denial = runPastDeadline(app, jdbc, export,
                        () -> files.lockActiveRole(user.tenantId(), user.appId(), binding.bizType(), binding.bizId(), binding.bizRole()),
                        () -> artifacts.recoverOwnedDirectForExecution(intent));
                assertAll("expired adopted recovery",
                        () -> assertThat(denial).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED"),
                        () -> assertThat(writeEvidence(jdbc, export)).isEqualTo(original),
                        () -> assertThat(peer.connections()).isEqualTo(before + 1));
                return;
            }
            releaseSuccessor.countDown();
            var completed = terminal(app, user, export.id());
            assertThat(completed.status()).isEqualTo(unknown ? ReportExportStatus.FAILED : ReportExportStatus.SUCCEEDED);
            if (!unknown) assertThat(completed.fileCode()).isNotBlank();
            var finalEvidence = writeEvidence(jdbc, export);
            if (failOriginalFilePublish) {
                assertThat(finalEvidence).containsEntry("ownership", "ADOPTED");
                assertThat(finalEvidence).containsAllEntriesOf(original.entrySet().stream()
                        .filter(entry -> !entry.getKey().equals("ownership"))
                        .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
                assertThat(jdbc.queryForObject("select count(*) from file_asset where idempotency_key=?",
                        Long.class, ReportExportStorageProof.writeKey(export))).isEqualTo(1);
            } else {
                assertThat(finalEvidence).isEqualTo(original);
            }
            assertThat(peer.connections()).as("successor must not issue a second PUT").isEqualTo(before + 1);
        } finally {
            if (failOriginalFilePublish) {
                jdbc.execute("drop trigger if exists fixture_reject_original_report_asset on file_asset; "
                        + "drop function if exists fixture_reject_original_report_asset()");
            }
            access.backgroundCheck.set(() -> {});
            releaseOld.countDown();
            releaseSuccessor.countDown();
            doCallRealMethod().when(nativeStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        }
    }

    private static void assertOriginalUnknown(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var exports = app.getBean(ReportExportApplicationService.class);
        var repository = app.getBean(ReportExportRepository.class);
        var worker = app.getBean(AsyncJobWorker.class);
        var transactions = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        int before = peer.connections();
        var rolledBack = transactions.execute(status -> {
            var export = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                    snapshotId, ReportExportFormat.XLSX, "rollback-report"));
            assertThat(worker.findById(export.asyncJobId())).isPresent();
            assertThat(repository.findById(user.appId(), user.tenantId(), export.id())).isPresent();
            status.setRollbackOnly();
            return export;
        });
        assertThat(worker.findById(rolledBack.asyncJobId())).isEmpty();
        assertThat(repository.findById(user.appId(), user.tenantId(), rolledBack.id())).isEmpty();
        assertThat(peer.connections()).isEqualTo(before);

        long secondApp = 870L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), secondApp, user.tenantId());
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(?,?,?,'ACTIVE',now(),now(),now())
                """, MybatisPlusIdGenerator.nextId(), user.tenantId(), secondApp);

        var original = new AtomicReference<FileStorageOperation>();
        var rejectionFailure = new AtomicReference<AssertionError>();
        var nativeStorage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var loseResult = new AtomicBoolean(true);
        doAnswer(call -> {
            var operation = call.getArgument(0, FileStorageOperation.class);
            if (operation.systemProof() instanceof ReportExportStorageProof.Output proof && original.compareAndSet(null, operation)) {
                try {
                    rejectMismatches(app, operation, proof, secondApp);
                    assertThat(peer.connections()).as("rejected storage calls send nothing").isEqualTo(before);
                } catch (AssertionError failure) {
                    rejectionFailure.set(failure);
                }
            }
            var result = call.callRealMethod();
            if (loseResult.getAndSet(false)) throw new IllegalStateException("fixture dropped the completed PUT result");
            return result;
        }).when(nativeStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));

        var command = new ReportExportApplicationService.SubmitReportExportCommand(snapshotId, ReportExportFormat.XLSX, "lost-report");
        var submitted = exports.submit(user, command);
        var failed = terminal(app, user, submitted.id());
        assertThat(rejectionFailure.get()).isNull();
        assertThat(original.get()).isNotNull();
        assertThat(failed.status()).isEqualTo(ReportExportStatus.FAILED);
        assertThat(failed.fileCode()).isNull();
        assertThat(peer.connections()).as("only the original PUT reached MinIO").isEqualTo(before + 1);

        var beforeRetry = writeEvidence(jdbc, failed);
        assertThat(beforeRetry).containsEntry("wire_result", "UNKNOWN").containsEntry("ownership", "UNADOPTED")
                .containsEntry("requested_execution_reference", "report-export:job:" + failed.asyncJobId());

        var first = original.get();
        var id = first.identity();
        var repeated = new CreateInternalArtifactCommand(user.tenantId(), ReportExportStorageProof.outputBinding(failed),
                id.contentType(), id.sizeBytes(), id.checksumSha256(), new InputStream() {
                    @Override public int read() { throw new AssertionError("original obligation must win before reading another body"); }
                }, id.idempotencyKey(), user.appContext(), first.execution().executionReference(),
                first.systemProof(), first.internalPurpose());
        var artifacts = app.getBean(InternalArtifactApplicationService.class);
        assertThatThrownBy(() -> artifacts.createDirectForExecution(repeated)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        assertThat(writeEvidence(jdbc, failed)).isEqualTo(beforeRetry);
        assertThat(peer.connections()).isEqualTo(before + 1);

        assertThat(exports.submit(user, command).id()).isEqualTo(failed.id());
        app.getBean(AsyncJobControlService.class).retry(user.tenantId(), user.appId(), failed.asyncJobId());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var retried = worker.findById(failed.asyncJobId()).orElseThrow();
            assertThat(retried.attempts()).isEqualTo(2);
            assertThat(retried.status()).isEqualTo(AsyncJobStatus.FAILED);
        });
        assertThat(writeEvidence(jdbc, failed)).isEqualTo(beforeRetry);
        assertThat(peer.connections()).as("retry retains the same UNKNOWN without a new PUT").isEqualTo(before + 1);

        var other = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                snapshotId, ReportExportFormat.XLSX, "another-export-of-the-same-snapshot"));
        assertThat(terminal(app, user, other.id()).status()).isEqualTo(ReportExportStatus.SUCCEEDED);
        assertThat(writeEvidence(jdbc, other)).containsEntry("wire_result", "RETURNED").containsEntry("ownership", "ADOPTED")
                .doesNotContainEntry("object_key", beforeRetry.get("object_key"));
        assertThat(writeEvidence(jdbc, failed)).isEqualTo(beforeRetry);
        assertThat(peer.connections()).as("another accepted export owns its own PUT").isEqualTo(before + 2);
    }

    private static Map<String, Object> writeEvidence(JdbcTemplate jdbc, ReportExport export) {
        return jdbc.queryForMap("""
                select id, object_key, target_revision_id, dispatch_token, dispatch_deadline, admitted_at, wire_started_at,
                       wire_result, ownership, requested_execution_reference, drain_evidence, content_type, size_bytes, checksum_sha256
                from file_storage_write_obligation where tenant_id=? and source_app_id=? and idempotency_key=?
                """, export.tenantId(), export.sourceAppId(), ReportExportStorageProof.writeKey(export));
    }

    private static void rejectMismatches(ConfigurableApplicationContext app, FileStorageOperation operation,
            ReportExportStorageProof.Output proof, long secondApp) {
        var claim = proof.attempt();
        var candidates = List.of(
                new ReportExportAttempt(claim.sourceAppId(), claim.tenantId(), claim.jobId() + 1, claim.exportId(),
                        claim.snapshotId(), claim.sourceAppCode(), claim.requesterId(), claim.attempt(), claim.startedAt(), true),
                new ReportExportAttempt(claim.sourceAppId(), claim.tenantId(), claim.jobId(), claim.exportId(),
                        claim.snapshotId(), claim.sourceAppCode(), claim.requesterId() + 1, claim.attempt(), claim.startedAt(), true),
                new ReportExportAttempt(claim.sourceAppId(), claim.tenantId(), claim.jobId(), claim.exportId(),
                        claim.snapshotId(), claim.sourceAppCode(), claim.requesterId(), claim.attempt() + 1, claim.startedAt(), true),
                new ReportExportAttempt(secondApp, claim.tenantId(), claim.jobId(), claim.exportId(),
                        claim.snapshotId(), "app-" + secondApp, claim.requesterId(), claim.attempt(), claim.startedAt(), true));
        for (var candidate : candidates) {
            var forged = new ReportExportStorageProof.Output(candidate, proof.contentType(), proof.sizeBytes(), proof.checksumSha256());
            rejectUse(app, operation, forged, Execution.system(candidate.tenantId(), candidate.sourceAppId(), candidate.executionReference()));
        }
        rejectUse(app, operation, new ReportExportStorageProof.Output(claim, proof.contentType(), proof.sizeBytes() + 1, proof.checksumSha256()),
                operation.execution());
        rejectUse(app, operation, new ReportExportStorageProof.Output(claim, proof.contentType(), proof.sizeBytes(), "0".repeat(64)),
                operation.execution());

        var managed = app.getBean(ManagedStorageCredentials.class);
        var authority = app.getBean(StorageExecutionAuthority.class);
        var lease = managed.authorize(authority.resolve(operation), operation, operation.target());
        var jdbc = app.getBean(JdbcTemplate.class);
        assertThat(jdbc.update("update report_export set status='CANCELLED' where id=? and status='RUNNING'", claim.exportId())).isOne();
        try {
            assertThatThrownBy(() -> lease.withAws((key, secret, token, expiry) -> {
                throw new AssertionError("changed report owner reached material callback");
            })).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        } finally {
            assertThat(jdbc.update("update report_export set status='RUNNING' where id=? and status='CANCELLED'", claim.exportId())).isOne();
        }
    }

    private static void rejectUse(ConfigurableApplicationContext app, FileStorageOperation operation,
            ReportExportStorageProof proof, Execution execution) {
        var forged = StorageOperationFixture.copy(operation, operation.action(), execution, proof, operation.internalPurpose());
        var authority = app.getBean(StorageExecutionAuthority.class);
        var managed = app.getBean(ManagedStorageCredentials.class);
        assertThatThrownBy(() -> managed.authorize(authority.resolve(forged), forged, forged.target()))
                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
    }

    private static CompletableFuture<ReportExportStorageProof.SnapshotPayload> verifySourceDenials(ConfigurableApplicationContext app,
            NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) {
        var result = new CompletableFuture<ReportExportStorageProof.SnapshotPayload>();
        var storage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        doAnswer(call -> {
            var operation = call.getArgument(0, FileStorageOperation.class);
            if (operation.systemProof() instanceof ReportExportStorageProof.SnapshotPayload proof && !result.isDone()) {
                int before = peer.connections();
                var payload = proof.payload();
                var substitute = new ReportSnapshotExternalPayload("other_slot", payload.kind(), payload.fileCode(),
                        payload.contentType(), payload.rowCount(), payload.byteSize(), payload.checksumSha256(), payload.rowOffset());
                try {
                    rejectUse(app, operation, new ReportExportStorageProof.SnapshotPayload(proof.attempt(), substitute), operation.execution());
                    var signing = StorageOperationFixture.copy(operation, FileStorageOperation.Action.SIGN_ACCESS,
                            operation.execution(), proof, operation.internalPurpose());
                    rejectUse(app, signing, proof, operation.execution());
                    assertThat(peer.connections()).as("unlisted manifest descriptor and signing send nothing").isEqualTo(before);
                    result.complete(proof);
                } catch (AssertionError failure) {
                    result.completeExceptionally(failure);
                }
            }
            return call.callRealMethod();
        }).when(storage).openObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());
        return result;
    }

    private static void assertFileBackedPdf(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId, Long credentialId,
            OwnedMinioFixture minio, MinioClient reader, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        int before = peer.connections();
        var exports = app.getBean(ReportExportApplicationService.class);
        var transactions = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        var submitted = transactions.execute(status -> {
            var accepted = exports.submit(user, new ReportExportApplicationService.SubmitReportExportCommand(
                    snapshotId, ReportExportFormat.PDF, "file-backed-pdf"));
            assertThat(peer.connections()).as("PDF capability validation only reads authorized presentation metadata").isEqualTo(before);
            return accepted;
        });
        var complete = terminal(app, user, submitted.id());
        assertThat(complete.status()).as("file-backed PDF (%s)", complete.errorCode()).isEqualTo(ReportExportStatus.SUCCEEDED);
        var file = assertStoredOwnership(app, user, credentialId, complete, "REPORT_SNAPSHOT", 2);
        try (var bytes = reader.getObject(GetObjectArgs.builder().bucket(minio.bucket()).object((String) file.get("object_key")).build());
                var pdf = Loader.loadPDF(bytes.readAllBytes())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains(VALUE);
        }
        assertThat(peer.connections()).as("PDF reuses the worker's single bounded source read").isEqualTo(before + 2);
    }

    private static void externalizeFixtureSnapshot(ConfigurableApplicationContext app, SecurityContext user, Long snapshotId) {
        var snapshots = app.getBean(ReportResultSnapshotRepository.class);
        var inline = snapshots.findById(user.appId(), user.tenantId(), snapshotId).orElseThrow();
        var json = app.getBean(ReportCanonicalJson.class);
        var files = app.getBean(FileApplicationService.class);
        // Use the real chunk format and an owned managed File. Production snapshot writing has a separate authority.
        var snapshotStore = new FileBackedReportSnapshotStore(json, new ReportFilePort() {
            @Override
            public StoredFile save(WriteRequest request) {
                byte[] bytes = request.bytes();
                var asset = files.directUpload(new DirectFileUploadCommand(user, request.filename(), request.contentType(),
                        (long) bytes.length, request.checksumSha256(), "REPORT_SNAPSHOT_FIXTURE", "REPORT_SNAPSHOT",
                        snapshotId.toString(), "PAYLOAD", FileVisibility.INTERNAL, FileSensitivityLevel.RESTRICTED,
                        "report-snapshot-fixture:" + snapshotId, new ByteArrayInputStream(bytes)));
                return new StoredFile(asset.fileCode(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256());
            }

            @Override public byte[] read(ReadRequest request) { throw new AssertionError("fixture only seeds source bytes"); }
            @Override public void deleteSnapshotPayload(DeleteRequest request) { throw new AssertionError("fixture only seeds source bytes"); }
        });
        var table = new ReportTable(List.of(new ReportColumn("detail", ReportValueType.TEXT)),
                List.of(new ReportRow(Map.of("detail", ReportScalar.text("owned source chunk")))));
        var payload = new ReportSnapshotPayload(inline.payload().cellValues(), Map.of(),
                Map.of("detail", new ReportSlotResult("detail", ReportSlotType.TABLE, table)));
        var stored = snapshotStore.store(payload, new ReportSnapshotStore.SnapshotWriteRequest(
                user.appId(), user.tenantId(), snapshotId, 1L, "report-fixture"));
        assertThat(stored.externalPayloads()).hasSize(1);
        var base = inline.manifest();
        var manifest = new ReportSnapshotManifest(base.schemaVersion(), base.executionId(), base.reportDefinitionId(),
                base.reportVersionId(), base.sourceAppId(), base.tenantId(), base.definitionContentDigest(),
                base.compiledPlanDigest(), base.parameterDigest(), base.dataScopeDigest(), base.securityDigest(),
                base.compilerVersion(), base.executedAt(), base.zoneId(), base.locale(), base.datasetExecutionStamps(),
                Map.of("detail", List.of("detail")), base.repeatRegionRowCounts(), stored.externalPayloads(),
                json.read(json.readTree(new String(stored.encodedManifestPayload(), StandardCharsets.UTF_8)), ReportSnapshotPayload.class),
                stored.encodedPayloadBytes());
        assertThat(app.getBean(JdbcTemplate.class).update("""
                update report_result_snapshot set payload_storage_type='FILE_BACKED', result_payload_json=null,
                    manifest_json=?::jsonb,payload_digest=?
                where id=? and source_app_id=? and tenant_id=? and payload_storage_type='INLINE'
                """, json.write(manifest), stored.payloadDigest(), snapshotId, user.appId(), user.tenantId())).isOne();
        assertThat(snapshots.findById(user.appId(), user.tenantId(), snapshotId).orElseThrow().manifest().externalPayloads())
                .containsExactlyElementsOf(stored.externalPayloads());
    }

    private static Long submitOrdinary(HttpClient http, ConfigurableApplicationContext app, int port, String token,
            String path, String key) throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"format\":\"XLSX\",\"idempotencyKey\":\"" + key + "\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return Long.valueOf(app.getBean(ObjectMapper.class).readTree(response.body()).path("data").path("id").asText());
    }

    private static ReportExport terminal(ConfigurableApplicationContext app, SecurityContext user, Long exportId) {
        var repository = app.getBean(ReportExportRepository.class);
        var export = repository.findById(user.appId(), user.tenantId(), exportId).orElseThrow();
        var worker = app.getBean(AsyncJobWorker.class);
        await().atMost(Duration.ofSeconds(15)).until(() -> {
            var status = worker.findById(export.asyncJobId()).orElseThrow().status();
            return status == AsyncJobStatus.SUCCEEDED || status == AsyncJobStatus.FAILED;
        });
        return repository.findById(user.appId(), user.tenantId(), exportId).orElseThrow();
    }

    private static void assertStoredWorkbook(ConfigurableApplicationContext app, SecurityContext user, Long credentialId,
            OwnedMinioFixture minio, MinioClient reader, ReportExport export, String bizType, int uses) throws Exception {
        var file = assertStoredOwnership(app, user, credentialId, export, bizType, uses);
        try (var bytes = reader.getObject(GetObjectArgs.builder().bucket(minio.bucket()).object((String) file.get("object_key")).build());
                var workbook = new XSSFWorkbook(bytes)) {
            assertThat(workbook.getSheet("Report").getRow(0).getCell(0).getStringCellValue()).isEqualTo(VALUE);
        }
    }

    private static Map<String, Object> assertStoredOwnership(ConfigurableApplicationContext app, SecurityContext user, Long credentialId,
            ReportExport export, String bizType, int uses) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var file = jdbc.queryForMap("""
                select a.object_key,a.created_by_type,a.created_by_id,b.biz_type,b.biz_id,b.biz_role,
                       b.bound_by_type,b.bound_by_id,b.bound_execution_reference
                from file_asset a join file_binding b on a.id=b.file_id where a.file_code=?
                """, export.fileCode());
        assertThat(file).containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                .containsEntry("bound_by_type", "SYSTEM").containsEntry("bound_by_id", null)
                .containsEntry("biz_type", bizType).containsEntry("biz_role", "EXPORT_" + export.format())
                .containsEntry("biz_id", ("REPORT_SNAPSHOT".equals(bizType) ? export.snapshotId() : export.id()).toString())
                .containsEntry("bound_execution_reference", "report-export:job:" + export.asyncJobId());
        assertThat(jdbc.queryForList("""
                select actor_type,actor_id,source_app_id,execution_tenant_id
                from credential_use_log where credential_id=? and admission_phase='DISPATCH_ADMITTED' and execution_reference=?
                """, credentialId, "report-export:job:" + export.asyncJobId() + ":attempt:1"))
                .hasSize(uses).allSatisfy(row -> assertThat(row).containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                        .containsEntry("source_app_id", user.appId()).containsEntry("execution_tenant_id", user.tenantId()));
        return file;
    }

    private static SecurityContext session(ConfigurableApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        var user = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                app.getBean(AppContextResolver.class).requireAppContext(1L));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(user,
                RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return user.withSessionId(session.sessionId());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ReportFileFixture {
        @Bean
        FixtureBusinessAccess reportStorageBusinessAccess() {
            return new FixtureBusinessAccess();
        }

        @Bean
        InternalArtifactApplicationService reportStorageInternalArtifacts(FileRepository files, StorageWriteLifecycle writes,
                NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage nativeStorage,
                NotificationStorageApplicationPostgresTest.StorageFixture fixture, PlatformTransactionManager transactions,
                FileCodeGenerator codes, FileProperties properties, Clock clock, List<FileMutationGuard> guards,
                InternalArtifactBindingPolicyRegistry policies, AppContextResolver apps) {
            var admission = new StorageTargetAdmission() {
                @Override public Target currentTarget(Execution execution) { return fixture.target(); }
                @Override public void requireReservation(Execution execution, Target target) {
                    assertThat(target).isEqualTo(fixture.target());
                }
            };
            var storage = nativeStorage.storage();
            var owner = new FileStorageOwner(writes, files, storage, admission, MybatisPlusIdGenerator::nextId, transactions);
            return new InternalArtifactApplicationService(files, storage, MybatisPlusIdGenerator::nextId,
                    codes, clock, properties, policies, apps, guards, owner);
        }
    }

    static final class FixtureBusinessAccess implements ReportBusinessSnapshotAccessPort {
        final AtomicReference<ReportBusinessSnapshotBinding> binding = new AtomicReference<>();
        final AtomicReference<Runnable> backgroundCheck = new AtomicReference<>(() -> {});

        @Override
        public Optional<ReportBusinessSnapshotBinding> authorizeView(SecurityContext context, ReportBusinessReference reference) {
            return Optional.ofNullable(binding.get()).filter(value -> value.reference().equals(reference)
                    && value.sourceAppId().equals(context.appId()) && value.tenantId().equals(context.tenantId())
                    && context.isSuperAdmin());
        }

        @Override
        public Optional<ReportBusinessSnapshotBinding> authorizeExport(SecurityContext context, ReportBusinessReference reference) {
            if (context.sessionId() == null) backgroundCheck.get().run();
            return authorizeView(context, reference);
        }
    }
}
