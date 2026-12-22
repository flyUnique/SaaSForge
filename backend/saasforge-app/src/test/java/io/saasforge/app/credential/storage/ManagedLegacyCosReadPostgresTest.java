package io.saasforge.app.credential.storage;

import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.COSSigner;
import com.qcloud.cos.http.HttpMethodName;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.StorageCredentialAdoptionFactory;
import io.saasforge.app.credential.upgrade.VerifiedStorageAdoptionFixture;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.adapter.storage.ManagedObjectStoragePortFixture;
import io.saasforge.file.adapter.storage.tencent.ManagedTencentCosObjectStorage;
import io.saasforge.file.adapter.storage.tencent.OwnedLegacyCosTransport;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class ManagedLegacyCosReadPostgresTest {
    private static final long FILE = 93701L;
    private static final long BINDING = 93801L;
    private static final long REVISION = 93901L;
    private static final String CODE = "LEGACY-COS-AVAILABLE";
    private static final String REGION = "ap-hongkong";
    private static final String BUCKET = "old-fixture-1250000000";
    private static final String HOST = BUCKET + ".cos." + REGION + ".myqcloud.com";
    private static final String RAW_KEY = "legacy//original+%2F.txt";
    private static final String WIRE_PATH = "/legacy/%2Foriginal%2B%252F.txt";
    private static final String ACCESS = "synthetic-legacy-cos-access-id";
    private static final String SECRET = "synthetic-legacy-cos-secret-key";
    private static final byte[] CONTENT = "old COS bytes".getBytes(UTF_8);
    @TempDir static Path tlsDirectory;
    @TempDir Path directory;
    private static SSLContext serverTls;
    private static SSLContext clientTls;
    private static X509TrustManager trust;

    @BeforeAll
    static void createOwnedTlsIdentity() throws Exception {
        var path = tlsDirectory.resolve("cos.p12");
        char[] password = "owned-cos".toCharArray();
        var keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "fixture", "-keyalg", "EC", "-dname", "CN=" + HOST, "-validity", "2",
                "-ext", "SAN=dns:" + HOST, "-keystore", path.toString(), "-storepass", new String(password),
                "-storetype", "PKCS12", "-noprompt").redirectErrorStream(true).start();
        assertThat(keytool.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(keytool.exitValue()).withFailMessage(new String(keytool.getInputStream().readAllBytes(), UTF_8)).isZero();
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(path)) { store.load(input, password); }
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password);
        serverTls = SSLContext.getInstance("TLS");
        serverTls.init(keys.getKeyManagers(), null, null);
        var trusts = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trusts.init(store);
        trust = Arrays.stream(trusts.getTrustManagers()).filter(X509TrustManager.class::isInstance)
                .map(X509TrustManager.class::cast).findFirst().orElseThrow();
        clientTls = SSLContext.getInstance("TLS");
        clientTls.init(null, new TrustManager[] { trust }, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void verifiedCosReadRetainsOriginalSdkTargetPathAndApp(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var peer = new CosReadPeer()) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            VerifiedStorageAdoptionFixture.migrateBaseline(source);
            var jdbc = new JdbcTemplate(source);
            seedLegacyFile(jdbc);
            PlatformSchemaFixture.seedScope(source, 12L, 1L);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values(93999,1,12,'ACTIVE',now(),now(),now())
                    """);
            jdbc.update("""
                    insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at,source_app_id)
                    select 93899,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at+interval '1 second',12
                    from file_binding where id=?
                    """, BINDING);
            var original = ManagedTencentCosObjectStorage.legacyRegionalEndpoint(BUCKET, REGION);
            assertThat(original).isEqualTo(URI.create("https://" + HOST));
            var attempt = VerifiedStorageAdoptionFixture.verify(source, directory.resolve("legacy-cos.json"), """
                    {"targets":[{"revisionId":%d,"provider":"COS","bucket":"%s","endpoint":"%s","region":"%s",
                        "platformTenantId":1,"current":true,"accessKeyEnv":"TEST_LEGACY_STORAGE_ACCESS_KEY",
                        "secretKeyEnv":"TEST_LEGACY_STORAGE_SECRET_KEY"}],
                     "origins":[{"fileId":%d,"tenantId":1,"sourceAppId":1,"bindingId":%d,"targetRevisionId":%d}]}
                    """.formatted(REVISION, BUCKET, original, REGION, FILE, BINDING, REVISION), ACCESS, SECRET);
            assertThat(jdbc.queryForMap("""
                    select tenant_id,source_app_id,binding_id,object_key,native_object_path
                    from file_storage_legacy_pin where file_id=?
                    """, FILE)).containsEntry("tenant_id", 1L).containsEntry("source_app_id", 1L)
                    .containsEntry("binding_id", BINDING).containsEntry("object_key", RAW_KEY).containsEntry("native_object_path", WIRE_PATH);
            assertThat(new CredentialAdoptionReadiness(source).status(StorageCredentialPolicy.TYPE,
                    StorageCredentialAdoptionFactory.STAGE, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);

            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class, CosReadFixtureConfiguration.class,
                    ManagedStorageApplicationPostgresTest.CustomerConfiguration.class).web(WebApplicationType.NONE).run(
                        "--spring.datasource.url=" + database.getJdbcUrl(), "--spring.datasource.username=" + database.getUsername(),
                        "--spring.datasource.password=" + database.getPassword(), "--saasforge.redis.enabled=false",
                        "--saasforge.messaging.enabled=false", "--saasforge.bootstrap.admin.enabled=true",
                        "--saasforge.bootstrap.admin.execution-id=legacy-cos-fixture", "--saasforge.bootstrap.admin.username=admin",
                        "--saasforge.bootstrap.admin.password=Synthetic-Legacy-Cos-Admin-Only",
                        "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                        "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY,
                        "--saasforge.verification.code-secret=synthetic-test-verification-code-secret", "--test.verified-storage-attempt=" + attempt);
                    var fixture = new ManagedStorageApplicationPostgresTest.Fixture(app)) {
                var current = app.getBean(PlatformStorageTargetManagement.class).select(fixture.user, fixture.target.revisionId(),
                        fixture.binding.id(), null, 0);
                assertThat(current.currentRevisionId()).isEqualTo(fixture.target.revisionId().toString());
                assertThat(app.getBeansOfType(FileStorageOwner.class)).isEmpty();
                var pins = app.getBean(LegacyStorageReadPins.class);
                var pin = pins.find(1L, FILE, false).orElseThrow();
                assertThat(pin.target().endpoint()).isEqualTo(original.toString());
                assertThat(pin.target().region()).isEqualTo(REGION);
                assertThat(pin.target().bucket()).isEqualTo(BUCKET);
                var registeredTargets = app.getBean(StorageWriteRepository.class);
                var currentTarget = registeredTargets.globalTarget(Long.valueOf(current.currentRevisionId()));
                assertThat(currentTarget).isEqualTo(fixture.target);
                assertThat(currentTarget.provider()).isEqualTo("MINIO");
                assertThat(registeredTargets.globalTarget(REVISION)).isEqualTo(pin.target());
                var targetAdmission = new StorageTargetAdmission() {
                    @Override public Target currentTarget(Execution execution) { return currentTarget; }
                    @Override public void requireReservation(Execution execution, Target target) {
                        throw new AssertionError("Unexpected storage reservation");
                    }
                };
                var registryMismatch = new AtomicBoolean(true);
                var routedRevisions = new ArrayList<Long>();
                var routedTargets = mock(StorageWriteRepository.class, delegatesTo(registeredTargets));
                doAnswer(call -> {
                    Long revision = call.getArgument(0);
                    routedRevisions.add(revision);
                    var target = registeredTargets.globalTarget(revision);
                    if (registryMismatch.get() && revision.equals(REVISION)) {
                        return new Target(revision, target.provider(), target.bucket(), target.endpoint(), "ap-shanghai", null);
                    }
                    return target;
                }).when(routedTargets).globalTarget(anyLong());
                var cosTargets = new ArrayList<Target>();
                var clock = app.getBean(Clock.class);
                var authority = app.getBean(StorageExecutionAuthority.class);
                var scheduler = new ThreadPoolTaskScheduler();
                scheduler.initialize();
                try (var router = ManagedObjectStoragePortFixture.withCosAdapter(routedTargets, fixture.managed,
                        authority::resolve, clock, scheduler, target -> {
                            cosTargets.add(target);
                            return OwnedLegacyCosTransport.create(target, fixture.managed, clock, peer.address(), clientTls, trust);
                        })) {
                    var operation = new AtomicReference<FileStorageOperation>();
                    var lateDrift = new AtomicBoolean();
                    var storage = mock(ObjectStoragePort.class, delegatesTo(router));
                    doAnswer(call -> {
                        FileStorageOperation proof = call.getArgument(0);
                        operation.set(proof);
                        if (lateDrift.get()) jdbc.update("update file_binding set biz_role='LATE_DRIFT' where id=?", BINDING);
                        return router.getObject(proof, call.getArgument(1));
                    }).when(storage).getObject(any(FileStorageOperation.class), anyString());
                    var owner = new FileStorageOwner(fixture.writes, fixture.files, storage, targetAdmission,
                            fixture.ids::incrementAndGet, app.getBean(PlatformTransactionManager.class), pins);
                    var service = new FileApplicationService(fixture.files, storage, fixture.ids::incrementAndGet,
                            app.getBean(FileCodeGenerator.class), clock, new FileProperties(), List.of(), owner);

                    var read = read(fixture.user);
                    assertThatThrownBy(() -> service.readContentForAccess(read))
                            .isInstanceOf(FileAccessDeniedException.class).hasMessage("Exact scoped storage operation required");
                    assertThat(routedRevisions).containsExactly(REVISION);
                    assertThat(cosTargets).isEmpty();
                    assertThat(peer.reads).isEmpty();
                    assertThat(vaultUses(jdbc)).isZero();

                    registryMismatch.set(false);
                    assertThat(service.readContentForAccess(read).bytes()).containsExactly(CONTENT);
                    assertThat(service.readContentForAccessBounded(read, CONTENT.length).bytes()).containsExactly(CONTENT);
                    assertThat(routedRevisions).containsExactly(REVISION, REVISION);
                    assertThat(cosTargets).containsExactly(pin.target());
                    var proof = operation.get();
                    assertThat(proof.legacyRead().pin()).isEqualTo(pin);
                    assertThat(proof.objectKey()).isEqualTo(RAW_KEY);
                    assertThat(proof.dispatch()).isNull();
                    assertThat(peer.reads).containsExactly(new Wire("GET", HOST, HOST, WIRE_PATH, null, true),
                            new Wire("GET", HOST, HOST, WIRE_PATH, "bytes=0-" + CONTENT.length, true));
                    assertThat(jdbc.queryForList("""
                            select actor_type,actor_id,source_app_id,execution_tenant_id,execution_reference,binding_id
                            from credential_use_log where consumer_id=? and admission_phase='DISPATCH_ADMITTED'
                            """, REVISION)).hasSize(2).allSatisfy(row -> assertThat(row).containsEntry("actor_type", "SYS_USER")
                            .containsEntry("actor_id", fixture.user.actor().actorId()).containsEntry("source_app_id", 1L)
                            .containsEntry("execution_tenant_id", 1L).containsEntry("binding_id", pin.credentialBindingId())
                            .containsEntry("execution_reference", "file-storage:session:" + fixture.user.sessionId()));
                    assertThatThrownBy(() -> router.getObject(proof, RAW_KEY.replace("//", "/")))
                            .isInstanceOf(FileAccessDeniedException.class).hasMessage("Exact scoped storage operation required");
                    assertThatThrownBy(() -> service.createAccessUrl(new CreateFileAccessUrlCommand(fixture.user, CODE,
                            FileAccessAction.DOWNLOAD, "ORDER", "COS-OLD"))).hasMessage("Exact predecessor read required");

                    app.getBean(ManagedStorageApplicationPostgresTest.CustomerDirectory.class).enroll(12L, 1L, 99301L);
                    var anotherApp = fixture.customerSession(12L, 1L, 99301L);
                    assertThat(fixture.files.findBindingsByFileId(1L, 12L, FILE)).singleElement()
                            .satisfies(binding -> assertThat(binding.matchesRole("ORDER", "COS-OLD", "SOURCE")).isTrue());
                    operation.set(null);
                    assertThatThrownBy(() -> service.readContentForAccess(read(anotherApp))).isInstanceOf(FileAccessDeniedException.class);
                    assertThat(operation).hasValue(null);
                    jdbc.update("update file_binding set biz_role='EARLY_DRIFT' where id=?", BINDING);
                    try {
                        assertThatThrownBy(() -> service.readContentForAccess(read)).hasMessage("Predecessor source snapshot changed");
                        assertThat(operation).hasValue(null);
                    } finally {
                        jdbc.update("update file_binding set biz_role='SOURCE' where id=?", BINDING);
                    }
                    lateDrift.set(true);
                    try {
                        assertThatThrownBy(() -> service.readContentForAccess(read)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                        assertThat(operation.get().legacyRead().pin()).isEqualTo(pin);
                    } finally {
                        jdbc.update("update file_binding set biz_role='SOURCE' where id=?", BINDING);
                    }
                    assertThat(peer.reads).hasSize(2);
                    assertThat(vaultUses(jdbc)).isEqualTo(4L);
                    assertThat(jdbc.queryForObject("select count(*) from credential_use_log where consumer_id=?",
                            Long.class, currentTarget.revisionId())).isZero();
                    assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isZero();
                    assertThat(fixture.wires).hasValue(0);
                } finally {
                    scheduler.shutdown();
                }
            }
        }
    }

    private static long vaultUses(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from credential_use_log where consumer_id=?", Long.class, REVISION);
    }

    private static ReadFileContentForAccessCommand read(SecurityContext caller) {
        return new ReadFileContentForAccessCommand(caller, CODE, FileAccessAction.DOWNLOAD, "ORDER", "COS-OLD", Set.of("text/plain"));
    }

    private static void seedLegacyFile(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into file_asset(id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,checksum_sha256,
                    storage_provider,storage_bucket,object_key,upload_mode,idempotency_key,status,sensitivity_level,created_by_type,
                    created_by_id,created_at,updated_at)
                select ?,1,?,'old-cos.txt','text/plain','txt',?,?,'tencent-cos',?,?,'DIRECT','cos-old-direct','AVAILABLE','NORMAL',
                    'SYS_USER',id,now(),now() from sys_user where username='admin'
                """, FILE, CODE, CONTENT.length, Sha256Digests.bytes(CONTENT), BUCKET, RAW_KEY);
        jdbc.update("""
                insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at,source_app_id)
                select ?,tenant_id,id,'ORDER','COS-OLD','SOURCE','INTERNAL',created_by_type,created_by_id,created_at,1
                from file_asset where id=?
                """, BINDING, FILE);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CosReadFixtureConfiguration {
        @Bean LegacyStorageReadPins verifiedCosPins(JdbcTemplate jdbc, PlatformTransactionManager manager,
                @Value("${test.verified-storage-attempt}") Long attempt, ObjectProvider<ManagedStorageCredentials> credentials) {
            return new JdbcVerifiedLegacyStorageReadPins(jdbc, manager, attempt, credentials);
        }
    }

    private record Wire(String method, String host, String sni, String path, String range, boolean authorized) { }

    private static final class CosReadPeer implements AutoCloseable {
        private final HttpsServer server;
        private final List<Wire> reads = new CopyOnWriteArrayList<>();

        private CosReadPeer() throws IOException {
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
            server.createContext("/", exchange -> serve((HttpsExchange) exchange));
            server.start();
        }

        private InetSocketAddress address() { return server.getAddress(); }

        private void serve(HttpsExchange exchange) throws IOException {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                var request = exchange.getRequestURI();
                String sni = ((ExtendedSSLSession) exchange.getSSLSession()).getRequestedServerNames().stream()
                        .filter(SNIHostName.class::isInstance).map(SNIHostName.class::cast).map(SNIHostName::getAsciiName)
                        .findFirst().orElse(null);
                String host = headers.getFirst("Host");
                String range = headers.getFirst("Range");
                boolean authorized = "GET".equals(exchange.getRequestMethod()) && HOST.equals(host) && HOST.equals(sni)
                        && WIRE_PATH.equals(request.getRawPath()) && request.getRawQuery() == null
                        && (range == null || range.equals("bytes=0-" + CONTENT.length)) && validSignature(exchange, range);
                reads.add(new Wire(exchange.getRequestMethod(), host, sni, request.getRawPath(), range, authorized));
                if (!authorized) { exchange.sendResponseHeaders(403, -1); return; }
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                if (range != null) exchange.getResponseHeaders().set("Content-Range", "bytes 0-" + (CONTENT.length - 1) + "/" + CONTENT.length);
                exchange.sendResponseHeaders(range == null ? 200 : 206, CONTENT.length);
                exchange.getResponseBody().write(CONTENT);
            }
        }

        private static boolean validSignature(HttpsExchange exchange, String range) {
            String supplied = exchange.getRequestHeaders().getFirst("Authorization");
            if (supplied == null) return false;
            try {
                Map<String, String> fields = new LinkedHashMap<>();
                for (String part : supplied.split("&")) {
                    var pair = part.split("=", 2);
                    fields.put(pair[0], URLDecoder.decode(pair[1], UTF_8));
                }
                var signed = new LinkedHashMap<String, String>();
                for (String name : fields.get("q-header-list").split(";")) signed.put(name, exchange.getRequestHeaders().getFirst(name));
                if (!HOST.equals(signed.get("host")) || range != null && !range.equals(signed.get("range"))) return false;
                var times = fields.get("q-sign-time").split(";");
                return supplied.equals(new COSSigner().buildAuthorizationStr(HttpMethodName.GET,
                        exchange.getRequestURI().getPath(), signed, Map.of(), new BasicCOSCredentials(ACCESS, SECRET),
                        Date.from(Instant.ofEpochSecond(Long.parseLong(times[0]))),
                        Date.from(Instant.ofEpochSecond(Long.parseLong(times[1]))), true));
            } catch (RuntimeException malformed) {
                return false;
            }
        }

        @Override public void close() { server.stop(0); }
    }
}
