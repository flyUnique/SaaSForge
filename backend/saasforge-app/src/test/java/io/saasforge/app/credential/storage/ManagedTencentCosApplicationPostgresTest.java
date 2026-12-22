package io.saasforge.app.credential.storage;

import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSSigner;
import com.qcloud.cos.http.HttpMethodName;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.adapter.storage.tencent.ManagedTencentCosObjectStorage;
import io.saasforge.file.application.CompleteFileUploadCommand;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.CreatePresignedFileUploadCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.DiscardFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.application.PresignedFileUploadResult;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard;
import io.saasforge.retention.port.RetentionAppProvider;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.retention.port.RetentionTenantProvider;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ManagedTencentCosApplicationPostgresTest {
    private static final String CHECKSUM = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String SECRET_ID = "synthetic-owned-cos-app-id";
    private static final String SECRET = "synthetic-owned-cos-app-secret";
    private static final String TOKEN = "synthetic-owned-cos-app-token";
    @TempDir static Path directory;
    private static Path keyStorePath;
    private static SSLContext serverTls;
    private static SSLContext clientTls;

    @BeforeAll
    static void createOwnedTlsIdentity() throws Exception {
        keyStorePath = directory.resolve("fixture.p12");
        var keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "fixture", "-keyalg", "EC", "-dname", "CN=127.0.0.1", "-validity", "2",
                "-ext", "SAN=ip:127.0.0.1", "-keystore", keyStorePath.toString(), "-storepass", "changeit",
                "-storetype", "PKCS12", "-noprompt").redirectErrorStream(true).start();
        assertThat(keytool.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(keytool.exitValue()).withFailMessage(new String(keytool.getInputStream().readAllBytes(), UTF_8)).isZero();
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keyStorePath)) {
            store.load(input, "changeit".toCharArray());
        }
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, "changeit".toCharArray());
        serverTls = SSLContext.getInstance("TLS");
        serverTls.init(keys.getKeyManagers(), null, null);
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        clientTls = SSLContext.getInstance("TLS");
        clientTls.init(null, trust.getTrustManagers(), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void realVaultAuthorizesOneNativeCosWireAndRechecksCredentialAndSession(String image) throws Exception {
        runApp(image, this::exercise);
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ordinaryPresignedCompletionHashesTheBodyAndPinsTheVerifiedCosVersion(String image) throws Exception {
        runApp(image, this::exerciseVersionedPresign);
    }

    private static void runApp(String image, AppExercise test) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class).web(WebApplicationType.NONE).run(
                    "--spring.datasource.url=" + database.getJdbcUrl(),
                    "--spring.datasource.username=" + database.getUsername(),
                    "--spring.datasource.password=" + database.getPassword(),
                    "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                    "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=cos-native-fixture",
                    "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Cos-Admin-Only",
                    "--saasforge.credential.keyring.active-version=test",
                    "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    "--saasforge.verification.code-secret=synthetic-test-verification-code-secret")) {
                test.run(app);
            }
        }
    }

    private void exercise(ApplicationContext app) throws Exception {
        var wires = new CopyOnWriteArrayList<Wire>();
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
        server.createContext("/", exchange -> {
            try {
                var headers = exchange.getRequestHeaders();
                wires.add(new Wire(exchange.getRequestMethod(), exchange.getRequestURI(), headers.getFirst("Authorization"),
                        headers.getFirst("x-cos-security-token"), headers.getFirst("x-cos-meta-checksum-sha256"),
                        new String(exchange.getRequestBody().readAllBytes(), UTF_8)));
                exchange.getResponseHeaders().set("ETag", "\"900150983cd24fb0d6963f7d28e17f72\"");
                exchange.sendResponseHeaders(200, -1);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var writes = app.getBean(StorageWriteLifecycle.class);
            var managed = app.getBean(ManagedStorageCredentials.class);
            var credentials = app.getBean(CredentialManagementService.class);
            var user = session(app);
            var target = new Target(970001L, "COS", "fixture-1250000000", "https://127.0.0.1:" + server.getAddress().getPort(),
                    "ap-hongkong", null);
            writes.registerTarget(target, Execution.platform(user.tenantId(), "cos-native-fixture-registration"));
            var scope = CredentialScope.global();
            var credential = credentials.create(user, new CreateCredentialCommand(scope, "owned-storage-cos", "COS",
                    new CredentialMaterial.CloudAccessKey(CredentialMaterial.CloudVendor.TENCENT, SECRET_ID,
                            SECRET, TOKEN, Instant.now().plusSeconds(180)), null));
            managed.bind(user, target.revisionId(), credential.id());

            try (var storage = trustedStorage(target, managed)) {
                var accepted = reserve(writes, user, target, 970002L);
                put(storage, user, accepted);
                assertThat(writes.find(accepted.identity()).wireStartedAt()).isNotNull();
                assertThat(wires).hasSize(1);
                var wire = wires.getFirst();
                assertThat(wire.method()).isEqualTo("PUT");
                assertThat(wire.uri().getRawPath()).isEqualTo("/objects/970002/space%20%2B%25%E4%B8%AD.txt");
                assertThat(wire.authorization()).contains("q-ak=" + SECRET_ID);
                assertThat(wire.token()).isEqualTo(TOKEN);
                assertThat(wire.checksum()).isEqualTo(CHECKSUM);
                assertThat(wire.body()).isEqualTo("abc");

                assertThatThrownBy(() -> put(storage, user, accepted)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                var revoked = session(app);
                var stale = reserve(writes, revoked, target, 970003L);
                app.getBean(JdbcTemplate.class).update(
                        "update auth_refresh_session set status='REVOKED',revoked_at=now(),revoke_reason='cos-native-fixture' where id=?",
                        revoked.sessionId());
                assertThatThrownBy(() -> put(storage, revoked, stale)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(writes.find(stale.identity()).wireStartedAt()).isNull();

                var uploaded = fileOwnerUpload(app, user, target, writes, managed);
                assertThat(wires).hasSize(2);
                assertThat(wires.getLast().uri().getPath()).isEqualTo("/" + uploaded.identity().objectKey());
                assertThat(wires.getLast().authorization()).contains("q-ak=" + SECRET_ID);
                assertThat(wires.getLast().token()).isEqualTo(TOKEN);
                assertThat(wires.getLast().body()).isEqualTo("abc");

                var disabled = reserve(writes, user, target, 970004L);
                credentials.changeStatus(user, scope, credential.id(), 0, CredentialStatus.DISABLED);
                assertThatThrownBy(() -> put(storage, user, disabled)).hasMessageContaining("CREDENTIAL_INACTIVE");
                assertThat(writes.find(disabled.identity()).wireStartedAt()).isNull();
                assertThat(wires).hasSize(2);
            }
        } finally {
            server.stop(0);
        }
    }

    private static StorageWriteObligation fileOwnerUpload(ApplicationContext app, SecurityContext user, Target target,
            StorageWriteLifecycle writes, ManagedStorageCredentials managed) {
        return useFileService(app, target, writes, managed, new FileProperties(), (service, owner, storage) -> {
            var asset = service.directUpload(new DirectFileUploadCommand(user, "cos.txt", "text/plain", 3L, CHECKSUM, "TEST",
                    "COS_FIXTURE", "owner-write", "SOURCE", FileVisibility.INTERNAL, FileSensitivityLevel.NORMAL, "cos-owner-write",
                    new ByteArrayInputStream("abc".getBytes(UTF_8))));
            var row = writes.findByIdempotency(Execution.from(user), "cos-owner-write").orElseThrow();
            assertThat(row.identity().fileId()).isEqualTo(asset.fileId());
            assertThat(row.wireResult()).isEqualTo(StorageWriteObligation.WireResult.RETURNED);
            assertThat(row.ownership()).isEqualTo(StorageWriteObligation.Ownership.ADOPTED);
            assertThat(asset.storageProvider()).isEqualTo("tencent-cos");
            assertThat(asset.storageBucket()).isEqualTo(target.bucket());
            return row;
        });
    }

    private static <T> T useFileService(ApplicationContext app, Target target, StorageWriteLifecycle writes,
            ManagedStorageCredentials managed, FileProperties properties, FileExercise<T> action) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();
        String previousStore = System.setProperty("javax.net.ssl.trustStore", keyStorePath.toString());
        String previousPassword = System.setProperty("javax.net.ssl.trustStorePassword", "changeit");
        try (var storage = managed.createObjectStorage(scheduler)) {
            var ids = new AtomicLong(975000L);
            var files = app.getBean(FileRepository.class);
            var selector = new StorageTargetAdmission() {
                @Override public Target currentTarget(Execution execution) { return target; }
                @Override public void requireReservation(Execution execution, Target selected) {
                    assertThat(selected).isEqualTo(target);
                }
            };
            var owner = new FileStorageOwner(writes, files, storage, selector, ids::incrementAndGet,
                    app.getBean(PlatformTransactionManager.class));
            var service = new FileApplicationService(files, storage, ids::incrementAndGet, app.getBean(FileCodeGenerator.class),
                    Clock.systemUTC(), properties, List.of(), owner);
            return action.run(service, owner, storage);
        } finally {
            restore("javax.net.ssl.trustStore", previousStore);
            restore("javax.net.ssl.trustStorePassword", previousPassword);
            scheduler.shutdown();
        }
    }

    private void exerciseVersionedPresign(ApplicationContext app) throws IOException {
        var writes = app.getBean(StorageWriteLifecycle.class);
        var managed = app.getBean(ManagedStorageCredentials.class);
        var credentials = app.getBean(CredentialManagementService.class);
        var files = app.getBean(FileRepository.class);
        var user = session(app);
        String bizId = "cos-versioned-presign";
        try (var peer = new VersionedCosPeer(); var http = HttpClient.newBuilder().sslContext(clientTls).build()) {
            var target = new Target(970005L, "COS", "fixture-1250000000", peer.endpoint(), "ap-hongkong", null);
            writes.registerTarget(target, Execution.platform(user.tenantId(), "cos-versioned-fixture-registration"));
            var credential = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "cos-versioned-fixture", "COS",
                    new CredentialMaterial.CloudAccessKey(CredentialMaterial.CloudVendor.TENCENT, SECRET_ID, SECRET,
                            TOKEN, Instant.now().plusSeconds(180)), null));
            managed.bind(user, target.revisionId(), credential.id());
            var properties = new FileProperties();
            properties.setPresignedUploadTtl(Duration.ofSeconds(15));
            useFileService(app, target, writes, managed, properties, (service, owner, storage) -> {
                var upload = service.createPresignedUpload(new CreatePresignedFileUploadCommand(user, "cos.txt", "text/plain",
                        3L, CHECKSUM, "TEST", "COS_FIXTURE", bizId, "SOURCE", FileVisibility.INTERNAL,
                        FileSensitivityLevel.NORMAL, bizId));
                var complete = new CompleteFileUploadCommand(user, upload.fileCode(), CHECKSUM);
                assertThat(upload.headers()).containsEntry("x-cos-meta-checksum-sha256", CHECKSUM);
                assertThat(put(http, upload, "bad").statusCode()).isEqualTo(200);
                assertThatThrownBy(() -> service.completeUpload(complete)).isInstanceOf(FileValidationException.class);
                assertPending(writes, files, user, bizId, upload.fileCode());

                peer.versioning = Versioning.UNVERSIONED;
                assertThat(put(http, upload, "abc").headers().firstValue("x-cos-version-id")).isEmpty();
                assertThatThrownBy(() -> service.completeUpload(complete)).isInstanceOf(FileStorageException.class);
                assertPending(writes, files, user, bizId, upload.fileCode());

                peer.versioning = Versioning.SUSPENDED;
                assertThat(put(http, upload, "abc").headers().firstValue("x-cos-version-id")).contains("null");
                assertThatThrownBy(() -> service.completeUpload(complete)).isInstanceOf(FileStorageException.class);
                assertPending(writes, files, user, bizId, upload.fileCode());

                peer.versioning = Versioning.ENABLED;
                assertThat(put(http, upload, "abcd").statusCode()).isEqualTo(200);
                assertThatThrownBy(() -> service.completeUpload(complete)).isInstanceOf(FileStorageException.class);
                assertPending(writes, files, user, bizId, upload.fileCode());
                String version = put(http, upload, "abc").headers().firstValue("x-cos-version-id").orElseThrow();
                var transactions = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
                transactions.executeWithoutResult(status -> {
                    assertThat(service.completeUpload(complete).objectVersion()).isEqualTo(version);
                    status.setRollbackOnly();
                });
                assertPending(writes, files, user, bizId, upload.fileCode());
                var completed = service.completeUpload(complete);
                assertThat(completed.objectVersion()).isEqualTo(version);
                assertThat(completed.checksumSha256()).isEqualTo(CHECKSUM);
                assertThat(files.findAssetByCode(user.tenantId(), upload.fileCode()).orElseThrow().objectVersion()).isEqualTo(version);
                assertThat(writes.findByIdempotency(Execution.from(user), bizId).orElseThrow().ownership())
                        .isEqualTo(StorageWriteObligation.Ownership.ADOPTED);

                var replayVersion = put(http, upload, "bad").headers().firstValue("x-cos-version-id").orElseThrow();
                assertThat(replayVersion).isNotEqualTo(version);
                peer.versioning = Versioning.SUSPENDED;
                assertThat(put(http, upload, "bad").headers().firstValue("x-cos-version-id")).contains("null");
                var read = new ReadFileContentForAccessCommand(user, upload.fileCode(), FileAccessAction.DOWNLOAD,
                        "COS_FIXTURE", bizId, Set.of("text/plain"));
                assertThat(service.readContentForAccess(read).bytes()).isEqualTo("abc".getBytes(UTF_8));
                assertThat(service.readContentForAccessBounded(read, 3).bytes()).isEqualTo("abc".getBytes(UTF_8));
                var streamRead = new ReadOwnedFileContentCommand(user, user.tenantId(), upload.fileCode(),
                        FileAccessAction.DOWNLOAD, new ExpectedFileBinding("COS_FIXTURE", bizId, "SOURCE"), Set.of("text/plain"));
                try (var stream = service.openOwnedContentForAccessBounded(streamRead, 3)) {
                    assertThat(stream.readAllBytes()).isEqualTo("abc".getBytes(UTF_8));
                } catch (IOException failure) {
                    throw new AssertionError(failure);
                }
                var access = service.createAccessUrl(new CreateFileAccessUrlCommand(user, upload.fileCode(),
                        FileAccessAction.DOWNLOAD, "COS_FIXTURE", bizId));
                var result = send(http, HttpRequest.newBuilder(access.url()).GET().build());
                assertThat(result.statusCode()).isEqualTo(200);
                assertThat(result.body()).isEqualTo("abc");
                assertThat(peer.readVersions.subList(peer.readVersions.size() - 4, peer.readVersions.size()))
                        .containsExactly(version, version, version, version);
                var tampered = URI.create(access.url().toString().replace("versionId=" + version, "versionId=" + replayVersion));
                assertThat(tampered).isNotEqualTo(access.url());
                assertThat(send(http, HttpRequest.newBuilder(tampered).GET().build()).statusCode()).isEqualTo(403);

                var discard = new DiscardFileUploadCommand(user, upload.fileCode(), "COS_FIXTURE", bizId);
                transactions.executeWithoutResult(status -> service.discardOwnUpload(discard));
                var row = writes.findByIdempotency(Execution.from(user), bizId).orElseThrow();
                assertThat(runDeletion(app, user, files, storage, owner, 979001L)).isEqualTo(AsyncJobResultOutcome.FAILED);
                assertThat(peer.deletedVersions).isEmpty();
                peer.drainUploads();
                var jdbc = app.getBean(JdbcTemplate.class);
                await().atMost(Duration.ofSeconds(16)).until(() -> jdbc.queryForObject("select clock_timestamp()", java.sql.Timestamp.class)
                        .toInstant().isAfter(row.identity().presignExpiresAt()));
                writes.drained(new StorageWriteObligation.Dispatch(row.identity(), row.target(), row.dispatchToken()),
                        Execution.from(user), "owned-cos-peer-drained");
                var holds = app.getBean(RetentionHoldService.class);
                var hold = holds.create(user, new CreateRetentionHoldCommand(user.appId(), user.tenantId(),
                        InternalFileUploadRetentionContributor.TARGET_CODE, completed.fileId(), "COS version fixture", null));
                assertThat(runDeletion(app, user, files, storage, owner, 979002L)).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
                assertThat(service.cleanupDiscardedUpload(discard)).isFalse();
                assertThat(peer.deletedVersions).isEmpty();
                holds.release(user, hold.id());
                assertThat(runDeletion(app, user, files, storage, owner, 979003L)).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
                assertThat(service.cleanupDiscardedUpload(discard)).isTrue();
                assertThat(peer.deletedVersions).containsExactly(version);
                assertThat(peer.hasVersion(version)).isFalse();
                assertThat(peer.hasVersion(replayVersion)).isTrue();
                return completed;
            });
        }
    }

    private static AsyncJobResultOutcome runDeletion(ApplicationContext app, SecurityContext user, FileRepository files,
            ObjectStoragePort storage, FileStorageOwner owner, Long jobId) {
        var clock = app.getBean(Clock.class);
        var transactionManager = app.getBean(PlatformTransactionManager.class);
        var lock = app.getBean(RetentionExecutionLock.class);
        var holds = app.getBean(RetentionHoldLookup.class);
        var contributor = new FileObjectDeletionRetentionContributor(app.getBean(FileObjectDeletionRepository.class), files,
                storage, transactionManager, new TransactionalRetentionPhysicalCleanupGuard(lock, holds, clock, transactionManager), owner);
        var properties = new DataRetentionProperties();
        var coordinator = new RetentionCleanupCoordinator(new RetentionPolicyRegistry(List.of(contributor), properties),
                app.getBean(RetentionTenantProvider.class), app.getBean(RetentionAppProvider.class),
                holds, app.getBeanProvider(RetentionReferenceGuard.class).orderedStream().toList(), properties,
                clock, transactionManager, app.getBean(DataRetentionMetrics.class), lock, app.getBean(RetentionScanProgressStore.class));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var job = AsyncJob.create(user.tenantId(), user.appId(), jobId, AsyncJobRequester.system(),
                DataRetentionAsyncJobHandler.JOB_TYPE, "RETENTION", "cleanup", Map.of("dryRun", false), 3, null,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(5), "cos-versioned-deletion-fixture", now, ExecutionScope.APP);
        var jobs = app.getBean(AsyncJobRepository.class);
        jobs.insert(job);
        return new DataRetentionAsyncJobHandler(coordinator).handle(jobs.claimById(jobId, now).orElseThrow()).outcome();
    }

    private static void assertPending(StorageWriteLifecycle writes, FileRepository files, SecurityContext user,
            String bizId, String fileCode) {
        var pending = writes.findByIdempotency(Execution.from(user), bizId).orElseThrow();
        assertThat(pending.observedAt()).isNull();
        assertThat(pending.ownership()).isEqualTo(StorageWriteObligation.Ownership.UNADOPTED);
        var asset = files.findAssetByCode(user.tenantId(), fileCode).orElseThrow();
        assertThat(asset.status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        assertThat(asset.objectVersion()).isNull();
    }

    private static HttpResponse<String> put(HttpClient http, PresignedFileUploadResult upload, String content) {
        var request = HttpRequest.newBuilder(upload.uploadUrl()).timeout(Duration.ofSeconds(5));
        upload.headers().forEach(request::header);
        return send(http, request.PUT(HttpRequest.BodyPublishers.ofString(content)).build());
    }

    private static HttpResponse<String> send(HttpClient http, HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException failure) {
            throw new AssertionError(failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static final class VersionedCosPeer implements AutoCloseable {
        private final HttpsServer server;
        private volatile Versioning versioning = Versioning.ENABLED;
        private final List<String> readVersions = new CopyOnWriteArrayList<>();
        private final List<String> deletedVersions = new CopyOnWriteArrayList<>();
        private final Map<String, ObjectVersion> versions = new LinkedHashMap<>();
        private long sequence;
        private ObjectVersion latest;
        private boolean uploadsDrained;

        private VersionedCosPeer() throws IOException {
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
            server.createContext("/", this::handle);
            server.start();
        }

        private String endpoint() { return "https://127.0.0.1:" + server.getAddress().getPort(); }
        private synchronized void drainUploads() { uploadsDrained = true; }
        private synchronized boolean hasVersion(String version) { return versions.containsKey(version); }

        private synchronized void handle(HttpExchange exchange) throws IOException {
            try (exchange) {
                var query = parameters(exchange.getRequestURI().getRawQuery());
                if (!hasCosSignature(exchange, query)) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                var headers = exchange.getResponseHeaders();
                if ("PUT".equals(exchange.getRequestMethod())) {
                    if (uploadsDrained) {
                        exchange.sendResponseHeaders(403, -1);
                        return;
                    }
                    String version = switch (versioning) {
                        case ENABLED -> "version-" + ++sequence;
                        case SUSPENDED -> "null";
                        case UNVERSIONED -> null;
                    };
                    latest = new ObjectVersion(version, exchange.getRequestBody().readAllBytes(),
                            exchange.getRequestHeaders().getFirst("x-cos-meta-checksum-sha256"));
                    versions.put(version, latest);
                    if (version != null) headers.set("x-cos-version-id", version);
                    exchange.sendResponseHeaders(200, -1);
                    return;
                }
                String requested = query.get("versionId");
                if ("DELETE".equals(exchange.getRequestMethod())) {
                    if (requested == null) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    deletedVersions.add(requested);
                    versions.remove(requested);
                    headers.set("x-cos-version-id", requested);
                    exchange.sendResponseHeaders(204, -1);
                    return;
                }
                var object = requested == null ? latest : versions.get(requested);
                if (object == null) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                readVersions.add(requested == null ? "latest" : requested);
                if (object.version() != null) headers.set("x-cos-version-id", object.version());
                headers.set("Content-Type", "text/plain");
                headers.set("Content-Length", Integer.toString(object.content().length));
                if (object.checksum() != null) headers.set("x-cos-meta-checksum-sha256", object.checksum());
                if ("HEAD".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(200, -1);
                } else {
                    exchange.sendResponseHeaders(200, object.content().length);
                    exchange.getResponseBody().write(object.content());
                }
            }
        }

        private static boolean hasCosSignature(HttpExchange exchange, Map<String, String> query) {
            var headers = exchange.getRequestHeaders();
            String auth = headers.getFirst("Authorization");
            boolean presigned = auth == null;
            if (presigned) auth = query.get("sign");
            if (auth == null || !TOKEN.equals(presigned ? query.get("x-cos-security-token") : headers.getFirst("x-cos-security-token")))
                return false;
            var fields = parameters(auth);
            var signedHeaders = new LinkedHashMap<String, String>();
            for (String header : fields.get("q-header-list").split(";")) signedHeaders.put(header, headers.getFirst(header));
            var signedQuery = new LinkedHashMap<String, String>();
            query.forEach((key, value) -> {
                if (List.of(fields.get("q-url-param-list").split(";")).stream().anyMatch(key::equalsIgnoreCase))
                    signedQuery.put(key, value);
            });
            if (query.containsKey("versionId") && !signedQuery.containsKey("versionId")) return false;
            var times = fields.get("q-sign-time").split(";");
            var official = new COSSigner().buildAuthorizationStr(HttpMethodName.valueOf(exchange.getRequestMethod()),
                    exchange.getRequestURI().getPath(), signedHeaders, signedQuery,
                    new BasicSessionCredentials(SECRET_ID, SECRET, TOKEN),
                    Date.from(Instant.ofEpochSecond(Long.parseLong(times[0]))),
                    Date.from(Instant.ofEpochSecond(Long.parseLong(times[1]))), true);
            return auth.equals(official);
        }

        private static Map<String, String> parameters(String query) {
            var result = new LinkedHashMap<String, String>();
            if (query != null) {
                for (String entry : query.split("&")) {
                    var parts = entry.split("=", 2);
                    result.put(URLDecoder.decode(parts[0], UTF_8), parts.length == 2 ? URLDecoder.decode(parts[1], UTF_8) : "");
                }
            }
            return result;
        }

        @Override public void close() { server.stop(0); }
        private record ObjectVersion(String version, byte[] content, String checksum) { }
    }

    private enum Versioning { ENABLED, SUSPENDED, UNVERSIONED }

    @FunctionalInterface
    private interface FileExercise<T> { T run(FileApplicationService service, FileStorageOwner owner, ObjectStoragePort storage); }

    @FunctionalInterface
    private interface AppExercise { void run(ApplicationContext app) throws Exception; }

    private static SecurityContext session(ApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                app.getBean(AppContextResolver.class).requireAppContext(1L));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(context,
                RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private static StorageWriteObligation reserve(StorageWriteLifecycle writes, SecurityContext user, Target target, long id) {
        var execution = Execution.from(user);
        var identity = new Identity(id, user.tenantId(), user.appId(), id + 100000, id + 200000, target.revisionId(),
                "objects/" + id + "/space +%中.txt", "FILE" + id, "COS_FIXTURE", "asset-" + id, "SOURCE",
                "text/plain", 3L, CHECKSUM, Mode.DIRECT, null, null);
        writes.reserve(identity, execution);
        writes.admit(identity, execution, Duration.ofSeconds(60));
        return writes.find(identity);
    }

    private static void put(ManagedTencentCosObjectStorage storage, SecurityContext user, StorageWriteObligation row) {
        var proof = StorageOperationFixture.operation(FileStorageOperation.Action.WRITE, Execution.from(user), row, null, null);
        var id = row.identity();
        storage.putObject(new StorageCredentialExecution.Session(user), proof, new PutObjectRequest(id.fileCode(), id.objectKey(),
                id.contentType(), id.sizeBytes(), id.checksumSha256(), new ByteArrayInputStream("abc".getBytes(UTF_8))));
    }

    private static ManagedTencentCosObjectStorage trustedStorage(Target target, ManagedStorageCredentials managed) {
        String previousStore = System.setProperty("javax.net.ssl.trustStore", keyStorePath.toString());
        String previousPassword = System.setProperty("javax.net.ssl.trustStorePassword", "changeit");
        try {
            return new ManagedTencentCosObjectStorage(target, managed, Clock.systemUTC());
        } finally {
            restore("javax.net.ssl.trustStore", previousStore);
            restore("javax.net.ssl.trustStorePassword", previousPassword);
        }
    }

    private static void restore(String property, String previous) {
        if (previous == null) System.clearProperty(property);
        else System.setProperty(property, previous);
    }

    private record Wire(String method, URI uri, String authorization, String token, String checksum, String body) { }
}
