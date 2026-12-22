package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.VerifiedStorageAdoptionFixture;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.file.adapter.storage.ManagedObjectStoragePort;
import io.saasforge.file.adapter.storage.minio.MinioObjectStoragePort;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.minio.MinioClient;
import io.minio.SetBucketVersioningArgs;
import io.minio.messages.VersioningConfiguration;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class ManagedLegacyMinioCompletionPostgresTest {
    private static final long FILE = 92701L;
    private static final long BINDING = 92801L;
    private static final long REVISION = 92901L;
    private static final String CODE = "LEGACY-PRESIGNED-ONE";
    private static final String RAW_KEY = "predecessor//upload+%2F.txt";
    private static final byte[] ORIGINAL = "historic bytes".getBytes(StandardCharsets.UTF_8);
    private static final byte[] DIFFERENT = "replaced bytes".getBytes(StandardCharsets.UTF_8);
    private static final String SHA = Sha256Digests.bytes(ORIGINAL);
    private static final String SAVED_SHA = SHA.toUpperCase(Locale.ROOT);
    private static final int UNVERSIONED = 1;
    private static final int MISSING_SHA = 2;
    private static final int EXPIRED = 3;
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void oldPresignCompletesToVerifiedNativeVersionAndLaterPutCannotChangeFile(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var minio = new OwnedMinioFixture(); var http = HttpClient.newHttpClient()) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            VerifiedStorageAdoptionFixture.migrateBaseline(source);
            var jdbc = new JdbcTemplate(source);
            PlatformSchemaFixture.seedScope(source, 12L, 1L);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values(92999,1,12,'ACTIVE',now(),now(),now())
                    """);
            var endpoint = minio.endpoint().replace("127.0.0.1", "localhost");
            var expiresAt = Instant.now().plusSeconds(900).truncatedTo(ChronoUnit.MICROS);
            var oldProperties = new FileProperties();
            oldProperties.getStorage().setBucket(minio.bucket());
            var oldSdk = MinioClient.builder().endpoint(endpoint).credentials(minio.access(), minio.secret()).build();
            try (var oldStorage = new MinioObjectStoragePort(oldSdk, oldProperties)) {
                seedPending(jdbc, minio.bucket(), UNVERSIONED, SHA, expiresAt);
                assertThat(put(http, oldGrant(oldStorage, UNVERSIONED, SHA, expiresAt), ORIGINAL)).isNull();
                oldSdk.setBucketVersioning(SetBucketVersioningArgs.builder().bucket(minio.bucket())
                        .config(new VersioningConfiguration(VersioningConfiguration.Status.ENABLED, null, null, null)).build());
                seedPending(jdbc, minio.bucket(), 0, SAVED_SHA, expiresAt);
                seedSecondAppBinding(jdbc);
                var grant = oldGrant(oldStorage, 0, SHA, expiresAt);
                assertThat(grant.uploadUrl().getRawPath()).isEqualTo("/" + minio.bucket() + "/predecessor/upload%2B%252F.txt");
                assertThat(put(http, grant, DIFFERENT)).isNotBlank().isNotEqualTo("null");
                // The predecessor's authenticated SDK also wrote checksum metadata without validating the bytes.
                oldStorage.putObject(new PutObjectRequest(CODE, RAW_KEY, "text/plain", (long) DIFFERENT.length,
                        SHA, new ByteArrayInputStream(DIFFERENT)));
                seedPending(jdbc, minio.bucket(), MISSING_SHA, null, expiresAt);
                assertThat(put(http, oldGrant(oldStorage, MISSING_SHA, null, expiresAt), ORIGINAL)).isNotBlank();
                var expiredAt = Instant.now().plusSeconds(8).truncatedTo(ChronoUnit.MICROS);
                seedPending(jdbc, minio.bucket(), EXPIRED, SHA, expiredAt);
                assertThat(put(http, oldGrant(oldStorage, EXPIRED, SHA, expiredAt), ORIGINAL)).isNotBlank();
                var attempt = VerifiedStorageAdoptionFixture.verify(source, directory.resolve("pending.json"), """
                        {"targets":[{"revisionId":%d,"provider":"MINIO","bucket":"%s","endpoint":"%s","region":"us-east-1",
                            "boundedReadRegion":"us-east-1","platformTenantId":1,"current":true,
                            "accessKeyEnv":"TEST_LEGACY_STORAGE_ACCESS_KEY","secretKeyEnv":"TEST_LEGACY_STORAGE_SECRET_KEY"}],
                         "origins":[%s]}
                        """.formatted(REVISION, minio.bucket(), endpoint, origins()), minio.access(), minio.secret());

                var originalPin = jdbc.queryForMap("select * from file_storage_legacy_pin where file_id=?", FILE);
                try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class, PendingCompletionFixture.class,
                        ManagedStorageApplicationPostgresTest.CustomerConfiguration.class)
                        .web(WebApplicationType.SERVLET).run("--server.address=127.0.0.1", "--server.port=0",
                            "--spring.datasource.url=" + database.getJdbcUrl(),
                            "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(),
                            "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                            "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=legacy-storage-pending-fixture",
                            "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Storage-Admin-Only",
                            "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                            "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY,
                            "--saasforge.verification.code-secret=synthetic-test-verification-code-secret",
                            "--test.verified-storage-attempt=" + attempt);
                        var fixture = new ManagedStorageApplicationPostgresTest.Fixture(app)) {
                    app.getBean(PlatformStorageTargetManagement.class).select(fixture.user, fixture.target.revisionId(),
                            fixture.binding.id(), null, 0);
                    var tokens = app.getBean(AuthTokenService.class);
                    var token = tokens.issueToken(fixture.user).accessToken();
                    int port = ((WebServerApplicationContext) app).getWebServer().getPort();
                    assertRejected(complete(http, port, token, CODE, SHA), 500, "FILE_STORAGE_ERROR");
                    assertRejected(complete(http, port, token, code(UNVERSIONED), SHA), 500, "FILE_STORAGE_ERROR");
                    assertThat(put(http, grant, new byte[] { 1 })).isNotBlank();
                    assertRejected(complete(http, port, token, CODE, SHA), 500, "FILE_STORAGE_ERROR");
                    oldStorage.putObject(new PutObjectRequest(CODE, RAW_KEY, "application/octet-stream", (long) ORIGINAL.length,
                            SHA, new ByteArrayInputStream(ORIGINAL)));
                    assertRejected(complete(http, port, token, CODE, SHA), 500, "FILE_STORAGE_ERROR");
                    long nativeUses = vaultUses(jdbc);
                    assertRejected(complete(http, port, token, code(MISSING_SHA), null), 403, "FILE_ACCESS_DENIED");
                    assertRejected(complete(http, port, token, CODE, Sha256Digests.bytes(DIFFERENT)), 403, "FILE_ACCESS_DENIED");
                    var clock = app.getBean(Clock.class);
                    await().atMost(Duration.ofSeconds(12)).until(() -> clock.instant().isAfter(expiredAt));
                    assertRejected(complete(http, port, token, code(EXPIRED), SHA), 403, "FILE_ACCESS_DENIED");
                    app.getBean(ManagedStorageApplicationPostgresTest.CustomerDirectory.class).enroll(12L, 1L, 99201L);
                    var secondApp = fixture.customerSession(12L, 1L, 99201L);
                    assertThat(fixture.files.findBindingsByFileId(1L, 12L, FILE)).singleElement()
                            .satisfies(value -> assertThat(value.matchesRole("ORDER", "PENDING", "SOURCE")).isTrue());
                    assertRejected(complete(http, port, tokens.issueToken(secondApp).accessToken(), CODE, SHA), 403, "FILE_ACCESS_DENIED");
                    assertThat(vaultUses(jdbc)).isEqualTo(nativeUses);
                    assertStillPending(jdbc, FILE, expiresAt);
                    assertStillPending(jdbc, FILE + UNVERSIONED, expiresAt);
                    assertStillPending(jdbc, FILE + MISSING_SHA, expiresAt);
                    assertStillPending(jdbc, FILE + EXPIRED, expiredAt);
                    assertRejected(attemptResign(http, port, token), 403, "FILE_ACCESS_DENIED");
                    assertThat(vaultUses(jdbc)).isEqualTo(nativeUses);

                    var version = put(http, grant, ORIGINAL);
                    assertThat(version).isNotBlank().isNotEqualTo("null");
                    assertRollbackAndRevocation(http, port, token, fixture, expiresAt);

                    app.getBean(ManagedStorageApplicationPostgresTest.CustomerDirectory.class).enroll(1L, 1L, 99202L);
                    var actualCompleter = fixture.customerSession(1L, 1L, 99202L);
                    var transport = app.getBean(ControlledStorage.class);
                    int verifications = transport.nativeVerifications().get();
                    var completed = complete(http, port, tokens.issueToken(actualCompleter).accessToken(), CODE, SHA);
                    assertThat(completed.statusCode()).as(completed.body()).isEqualTo(200);
                    assertThat(transport.nativeVerifications()).hasValue(verifications + 1);
                    assertThat(jdbc.queryForMap("""
                            select status,object_version,object_key,checksum_sha256,idempotency_key,created_by_type,created_by_id
                            from file_asset where id=?
                            """, FILE)).containsEntry("status", "AVAILABLE").containsEntry("object_version", version)
                            .containsEntry("object_key", RAW_KEY).containsEntry("checksum_sha256", SAVED_SHA)
                            .containsEntry("idempotency_key", "old-presign-" + FILE)
                            .containsEntry("created_by_type", "SYS_USER").containsEntry("created_by_id", fixture.user.actor().actorId());
                    assertThat(jdbc.queryForObject("select upload_expires_at from file_asset where id=?", java.sql.Timestamp.class, FILE).toInstant())
                            .isEqualTo(expiresAt);

                    var receipt = jdbc.queryForMap("""
                            select c.credential_binding_id,c.original_binding_id,c.source_app_id,c.tenant_id,c.native_object_version,
                                c.verified_sha256,c.completed_by_type,c.completed_by_id
                            from file_storage_legacy_completion c join file_storage_legacy_pin p
                                on c.credential_binding_id=p.credential_binding_id and c.file_id=p.file_id
                            where c.file_id=?
                            """, FILE);
                    assertThat(receipt).containsEntry("native_object_version", version).containsEntry("verified_sha256", SHA)
                            .containsEntry("original_binding_id", BINDING).containsEntry("source_app_id", 1L)
                            .containsEntry("tenant_id", 1L).containsEntry("completed_by_type", "CUSTOMER")
                            .containsEntry("completed_by_id", actualCompleter.actor().actorId());
                    assertThatThrownBy(() -> jdbc.update("delete from file_storage_legacy_completion where file_id=?", FILE))
                            .hasMessageContaining("immutable");
                    assertThatThrownBy(() -> jdbc.update("""
                            insert into file_storage_legacy_completion select * from file_storage_legacy_completion where file_id=?
                            """, FILE)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                    var latest = put(http, grant, DIFFERENT);
                    assertThat(latest).isNotBlank().isNotEqualTo(version);
                    var service = app.getBean(FileApplicationService.class);
                    var read = new ReadFileContentForAccessCommand(fixture.user, CODE, FileAccessAction.DOWNLOAD,
                            "ORDER", "PENDING", Set.of("text/plain"));
                    assertThat(service.readContentForAccess(read).bytes()).containsExactly(ORIGINAL);
                    assertThat(service.readContentForAccessBounded(read, ORIGINAL.length).bytes()).containsExactly(ORIGINAL);
                    long uses = vaultUses(jdbc);
                    assertThat(complete(http, port, token, CODE, SHA).statusCode()).isEqualTo(200);
                    assertThat(vaultUses(jdbc)).isEqualTo(uses);
                    assertThat(jdbc.queryForObject("select count(*) from file_storage_legacy_completion", Long.class)).isOne();
                    assertThat(jdbc.queryForMap("select * from file_storage_legacy_pin where file_id=?", FILE)).isEqualTo(originalPin);
                    jdbc.update("update file_asset set object_version=? where id=?", latest, FILE);
                    try {
                        assertThatThrownBy(() -> service.readContentForAccess(read)).isInstanceOf(FileAccessDeniedException.class)
                                .hasMessage("Predecessor source snapshot changed");
                        assertThat(vaultUses(jdbc)).isEqualTo(uses);
                    } finally {
                        jdbc.update("update file_asset set object_version=? where id=?", version, FILE);
                    }
                    assertThat(fixture.wires).hasValue(0);
                    assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isZero();
                }
            }
        }
    }

    private static void assertRollbackAndRevocation(HttpClient http, int port, String token,
            ManagedStorageApplicationPostgresTest.Fixture fixture, Instant expiresAt) throws Exception {
        var jdbc = fixture.jdbc;
        Long credential = jdbc.queryForObject("select target_credential_id from credential_import_entry where target_consumer_id=?",
                Long.class, REVISION);
        var transport = fixture.app.getBean(ControlledStorage.class);
        transport.afterVerification().set(() -> fixture.credentials.changeStatus(fixture.user, CredentialScope.global(),
                credential, 0, CredentialStatus.DISABLED));
        assertRejected(complete(http, port, token, CODE, SHA), 403, "FILE_STORAGE_AUTHORITY_DENIED");
        assertStillPending(jdbc, FILE, expiresAt);
        fixture.credentials.changeStatus(fixture.user, CredentialScope.global(), credential, 1, CredentialStatus.ACTIVE);

        long uses = vaultUses(jdbc);
        int verifications = transport.nativeVerifications().get();
        var previous = jdbc.queryForMap("select status,current_version,policy_generation from credential where id=?", credential);
        transport.afterVerification().set(() -> {
            fixture.credentials.changeStatus(fixture.user, CredentialScope.global(), credential, 2, CredentialStatus.DISABLED);
            fixture.credentials.changeStatus(fixture.user, CredentialScope.global(), credential, 3, CredentialStatus.ACTIVE);
        });
        var stale = complete(http, port, token, CODE, SHA);
        assertThat(transport.nativeVerifications()).hasValue(verifications + 1);
        assertThat(vaultUses(jdbc)).isEqualTo(uses + 2);
        assertThat(jdbc.queryForMap("select status,current_version,policy_generation from credential where id=?", credential))
                .isEqualTo(previous);
        assertThat(jdbc.queryForObject("select version_no from credential where id=?", Long.class, credential)).isEqualTo(4L);
        assertRejected(stale, 403, "FILE_STORAGE_AUTHORITY_DENIED");
        assertStillPending(jdbc, FILE, expiresAt);

        jdbc.execute("alter table file_storage_legacy_completion add constraint fixture_abort_completion check (file_id<>" + FILE + ")");
        try {
            assertRejected(complete(http, port, token, CODE, SHA), 500, "INTERNAL_ERROR");
            assertStillPending(jdbc, FILE, expiresAt);
        } finally {
            jdbc.execute("alter table file_storage_legacy_completion drop constraint fixture_abort_completion");
        }
    }

    private static void assertRejected(HttpResponse<String> result, int status, String code) {
        assertThat(result.statusCode()).as(result.body()).isEqualTo(status);
        assertThat(result.body()).contains("\"code\":\"" + code + "\"");
    }

    private static long vaultUses(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from credential_use_log where consumer_id=?", Long.class, REVISION);
    }

    private static void assertStillPending(JdbcTemplate jdbc, long file, Instant expiresAt) {
        assertThat(jdbc.queryForMap("select status,object_version,idempotency_key from file_asset where id=?", file))
                .containsEntry("status", "PENDING_UPLOAD").containsEntry("object_version", null)
                .containsEntry("idempotency_key", "old-presign-" + file);
        assertThat(jdbc.queryForObject("select upload_expires_at from file_asset where id=?", java.sql.Timestamp.class, file).toInstant())
                .isEqualTo(expiresAt);
        assertThat(jdbc.queryForObject("select count(*) from file_storage_legacy_completion where file_id=?", Long.class, file)).isZero();
    }

    private static HttpResponse<String> attemptResign(HttpClient http, int port, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/files/presigned-uploads"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"filename":"historic.txt","contentType":"text/plain","sizeBytes":"%d","checksumSha256":"%s",
                         "filePurpose":"fixture","bizType":"ORDER","bizId":"PENDING","bizRole":"SOURCE","idempotencyKey":"old-presign-%d"}
                        """.formatted(ORIGINAL.length, SHA, FILE))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> complete(HttpClient http, int port, String token, String code, String sha) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/files/" + code + "/complete-upload"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(sha == null ? "{}" : "{\"checksumSha256\":\"" + sha + "\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String put(HttpClient http, PresignedUploadResponse grant, byte[] bytes) throws Exception {
        var request = HttpRequest.newBuilder(grant.uploadUrl()).PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
        grant.headers().forEach(request::header);
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response.headers().firstValue("x-amz-version-id").orElse(null);
    }

    private static PresignedUploadResponse oldGrant(MinioObjectStoragePort storage, int offset, String checksum, Instant expiresAt) {
        return storage.createPresignedUpload(new PresignedUploadRequest(code(offset), key(offset), "text/plain",
                (long) ORIGINAL.length, checksum, expiresAt));
    }

    private static String code(int offset) { return offset == 0 ? CODE : CODE + "-" + offset; }

    private static String key(int offset) { return offset == 0 ? RAW_KEY : RAW_KEY + "." + offset; }

    private static String origins() {
        return String.join(",", List.of(0, UNVERSIONED, MISSING_SHA, EXPIRED).stream().map(offset -> """
                {"fileId":%d,"tenantId":1,"sourceAppId":1,"bindingId":%d,"targetRevisionId":%d}
                """.formatted(FILE + offset, BINDING + offset, REVISION)).toList());
    }

    private static void seedPending(JdbcTemplate jdbc, String bucket, int offset, String checksum, Instant expiresAt) {
        long file = FILE + offset;
        jdbc.update("""
                insert into file_asset(id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,checksum_sha256,
                    storage_provider,storage_bucket,object_key,upload_mode,upload_expires_at,idempotency_key,status,sensitivity_level,
                    created_by_type,created_by_id,created_at,updated_at)
                select ?,1,?,'historic.txt','text/plain','txt',?,?,'minio',?,?,'PRESIGNED',?,?,'PENDING_UPLOAD','NORMAL',
                    'SYS_USER',id,now(),now() from sys_user where username='admin'
                """, file, code(offset), ORIGINAL.length, checksum, bucket, key(offset), java.sql.Timestamp.from(expiresAt), "old-presign-" + file);
        jdbc.update("""
                insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at,source_app_id)
                select ?,tenant_id,id,'ORDER','PENDING','SOURCE','INTERNAL',created_by_type,created_by_id,created_at,1
                from file_asset where id=?
                """, BINDING + offset, file);
    }

    private static void seedSecondAppBinding(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at,source_app_id)
                select 92899,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at+interval '1 second',12
                from file_binding where id=?
                """, BINDING);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PendingCompletionFixture {
        @Bean LegacyStorageReadPins verifiedStoragePins(JdbcTemplate jdbc, PlatformTransactionManager manager,
                @Value("${test.verified-storage-attempt}") Long attempt, ObjectProvider<ManagedStorageCredentials> credentials) {
            return new JdbcVerifiedLegacyStorageReadPins(jdbc, manager, attempt, credentials);
        }

        @Bean ControlledStorage controlledStorage(ManagedStorageCredentials credentials) {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            var nativeStorage = credentials.createObjectStorage(scheduler);
            var afterVerification = new AtomicReference<Runnable>();
            var nativeVerifications = new AtomicInteger();
            var observed = mock(ObjectStoragePort.class, delegatesTo(nativeStorage));
            doAnswer(call -> {
                var verification = nativeStorage.verifyLegacyUpload(call.getArgument(0));
                nativeVerifications.incrementAndGet();
                var action = afterVerification.getAndSet(null);
                if (action != null) action.run();
                return verification;
            }).when(observed).verifyLegacyUpload(any(FileStorageOperation.class));
            return new ControlledStorage(observed, nativeStorage, scheduler, afterVerification, nativeVerifications);
        }

        @Bean FileApplicationService controlledFileService(FileRepository files, ControlledStorage transport,
                StorageWriteLifecycle writes, FileCodeGenerator codes, Clock clock, FileProperties properties,
                List<FileMutationGuard> guards, PlatformTransactionManager manager, LegacyStorageReadPins pins) {
            var owner = new FileStorageOwner(writes, files, transport.storage(), mock(StorageTargetAdmission.class),
                    MybatisPlusIdGenerator::nextId, manager, pins);
            return new FileApplicationService(files, transport.storage(), MybatisPlusIdGenerator::nextId,
                    codes, clock, properties, guards, owner);
        }
    }

    private record ControlledStorage(ObjectStoragePort storage, ManagedObjectStoragePort nativeStorage,
            ThreadPoolTaskScheduler scheduler, AtomicReference<Runnable> afterVerification,
            AtomicInteger nativeVerifications) implements AutoCloseable {
        @Override public void close() {
            nativeStorage.close();
            scheduler.shutdown();
        }
    }
}
