package io.saasforge.file.application;

import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSSigner;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.internal.SkipMd5CheckStrategy;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.file.adapter.storage.tencent.ManagedTencentCosObjectStorage;
import io.saasforge.file.autoconfigure.FileStorageAutoConfiguration;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
@ExtendWith(OutputCaptureExtension.class)
class ManagedTencentCosNativeStorageTest {
    private static final String SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String ABC_ETAG = "\"900150983cd24fb0d6963f7d28e17f72\"";
    private static final String WRONG_ETAG = "\"00000000000000000000000000000000\"";
    private static final String KEY = "raw/space +%中文.txt";
    private static final String RAW_PATH = "/raw/space%20%2B%25%E4%B8%AD%E6%96%87.txt";
    private static final String BUCKET = "fixture-1250000000";
    private static final String SECRET_ID = "synthetic-cos-id";
    private static final String SECRET = "synthetic-cos-secret";
    private static final String TOKEN = "synthetic-cos-token";
    private static final SecurityContext CONTEXT = SecurityContext.systemExecution(
            new TenantContext(11L, "test", "TEST", "Test", 1), new AppContext(22L, "test", "Test", 1),
            "test", "owned-cos-fixture");
    private static final StorageCredentialExecution EXECUTION = new StorageCredentialExecution.Session(CONTEXT);
    @TempDir static Path directory;
    private static Path keyStorePath;
    private static SSLContext serverTls;
    private String originalGetMd5Setting;

    @BeforeEach
    void enablePinnedSdkFullGetMd5() {
        originalGetMd5Setting = System.setProperty(SkipMd5CheckStrategy.DISABLE_GET_OBJECT_MD5_VALIDATION_PROPERTY, "false");
    }

    @AfterEach
    void restorePinnedSdkFullGetMd5() {
        Fixture.restore(SkipMd5CheckStrategy.DISABLE_GET_OBJECT_MD5_VALIDATION_PROPERTY, originalGetMd5Setting);
    }

    @BeforeAll
    static void createOwnedTlsIdentity() throws Exception {
        keyStorePath = directory.resolve("fixture.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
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
    }

    @Test
    void writesPrivateChecksumAndExactRawKeyUsingTheOfficialCosSignature() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.put();
            assertThat(fixture.requests).hasSize(1);
            var wire = fixture.requests.getFirst();
            assertThat(wire.method()).isEqualTo("PUT");
            assertThat(wire.uri().getRawPath()).isEqualTo(RAW_PATH);
            assertThat(wire.uri().getRawQuery()).isNull();
            assertThat(wire.body()).isEqualTo("abc");
            assertThat(wire.headers().getFirst("Host")).isEqualTo(fixture.endpoint.getRawAuthority());
            assertThat(wire.headers().getFirst("x-cos-acl")).isEqualTo("private");
            assertThat(wire.headers().getFirst("x-cos-meta-checksum-sha256")).isEqualTo(SHA);
            assertThat(wire.headers().getFirst("x-cos-security-token")).isEqualTo(TOKEN);
            var signedHeaders = new LinkedHashMap<String, String>();
            for (String name : List.of("Host", "Content-Type", "Content-Length", "x-cos-acl", "x-cos-meta-checksum-sha256")) {
                signedHeaders.put(name, wire.headers().getFirst(name));
            }
            String auth = wire.headers().getFirst("Authorization");
            String[] times = parameter(auth, "q-sign-time").split(";");
            String official = new COSSigner().buildAuthorizationStr(HttpMethodName.PUT, "/" + KEY, signedHeaders, Map.of(),
                    new BasicSessionCredentials(SECRET_ID, SECRET, TOKEN),
                    Date.from(Instant.ofEpochSecond(Long.parseLong(times[0]))),
                    Date.from(Instant.ofEpochSecond(Long.parseLong(times[1]))), true);
            assertThat(auth).isEqualTo(official);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {307, 503, -1})
    void mutationFailureMakesOneAttemptAndCannotRedirectOrLeak(int status, CapturedOutput output) throws Exception {
        try (var fixture = new Fixture(status)) {
            assertThatThrownBy(fixture::put)
                    .isInstanceOf(FileStorageException.class)
                    .hasNoCause()
                    .hasMessageNotContaining(SECRET_ID).hasMessageNotContaining(SECRET)
                    .hasMessageNotContaining(TOKEN).hasMessageNotContaining(KEY);
            assertThat(fixture.requests).hasSize(1);
            assertThat(fixture.redirects).hasValue(0);
            assertThat(output.getAll()).doesNotContain(SECRET_ID, SECRET, TOKEN, KEY, RAW_PATH);
        }
    }

    @Test
    void lostDeleteResponseCannotReplayThroughTheSdkHttpLibrary() throws Exception {
        try (var fixture = new Fixture(-1)) {
            assertThatThrownBy(() -> fixture.storage.deleteObject(EXECUTION, fixture.operation(FileStorageOperation.Action.DELETE), KEY))
                    .isInstanceOf(FileStorageException.class).hasNoCause();
            assertThat(fixture.requests).extracting(Wire::method).containsExactly("DELETE");
        }
    }

    @Test
    void statFullRangeAndStreamingReadPreserveExistingShapeAndBound() throws Exception {
        try (var fixture = new Fixture(200)) {
            var read = fixture.operation(FileStorageOperation.Action.READ);
            var stat = fixture.storage.getObjectMetadata(EXECUTION, fixture.operation(FileStorageOperation.Action.STAT), KEY);
            assertThat(stat.sizeBytes()).isEqualTo(3L);
            assertThat(stat.checksumSha256()).isEqualTo(SHA);
            var full = fixture.storage.getObject(EXECUTION, read, KEY);
            assertThat(full.content()).isEqualTo("abc".getBytes(UTF_8));
            assertThat(full.contentType()).isEqualTo("text/plain");
            var bounded = fixture.storage.getObjectBounded(EXECUTION, read, KEY, 3);
            assertThat(bounded.content()).isEqualTo(full.content());
            assertThat(bounded.checksumSha256()).isEqualTo(SHA);
            try (var stream = fixture.storage.openObjectBounded(EXECUTION, read, KEY, 3)) {
                assertThat(stream.readAllBytes()).isEqualTo(full.content());
            }
            assertThatThrownBy(() -> fixture.storage.getObjectBounded(EXECUTION, read, KEY, 2))
                    .isInstanceOf(FileStorageException.class).hasNoCause();
            try (var stream = fixture.storage.openObjectBounded(EXECUTION, read, KEY, 2)) {
                assertThatThrownBy(stream::readAllBytes).isInstanceOf(IOException.class).hasNoCause();
            }
            fixture.storage.deleteObject(EXECUTION, fixture.operation(FileStorageOperation.Action.DELETE), KEY);
            assertThat(fixture.requests).extracting(Wire::method)
                    .containsExactly("HEAD", "GET", "GET", "GET", "GET", "GET", "DELETE");
            assertThat(fixture.requests.get(1).headers().getFirst("Range")).isNull();
            assertThat(fixture.requests.get(2).headers().getFirst("Range")).isEqualTo("bytes=0-3");
            assertThat(fixture.requests.get(3).headers().getFirst("Range")).isEqualTo("bytes=0-3");
        }
    }

    @Test
    void putRejectsBodyMd5MismatchWithoutReplay() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.etag = WRONG_ETAG;
            assertThatThrownBy(fixture::put).isInstanceOf(FileStorageException.class).hasNoCause();
            assertThat(fixture.requests).extracting(Wire::method).containsExactly("PUT");
        }
    }

    @Test
    void fullGetRejectsCorruptBodyWithoutReplay() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.body = "abd";
            assertThatThrownBy(() -> fixture.storage.getObject(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY))
                    .isInstanceOf(FileStorageException.class).hasNoCause();
            assertThat(fixture.requests).extracting(Wire::method).containsExactly("GET");
        }
    }

    @Test
    void fullGetKeepsThePinnedSdkDefaultWhenMd5ValidationHasNotBeenEnabled() throws Exception {
        System.clearProperty(SkipMd5CheckStrategy.DISABLE_GET_OBJECT_MD5_VALIDATION_PROPERTY);
        try (var fixture = new Fixture(200)) {
            fixture.body = "abd";
            assertThat(fixture.storage.getObject(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY).content())
                    .containsExactly((byte) 'a', (byte) 'b', (byte) 'd');
            assertThat(fixture.requests).extracting(Wire::method).containsExactly("GET");
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"\"bWQ1L2V0YWc=\"", "\"900150983cd24fb0d6963f7d28e17f72-2\"", WRONG_ETAG})
    void sdkSkipsMissingV4MultipartAndSseCustomerEtags(String etag) throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.etag = etag;
            fixture.sseCustomer = WRONG_ETAG.equals(etag);
            fixture.put();
            assertThat(fixture.storage.getObject(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY).content())
                    .containsExactly((byte) 'a', (byte) 'b', (byte) 'c');
            assertThat(fixture.requests).extracting(Wire::method).containsExactly("PUT", "GET");
        }
    }

    @Test
    void sdkRejectsNonHexOrdinaryPutEtagButSkipsItForGet() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.etag = "\"zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz\"";
            assertThatThrownBy(fixture::put).isInstanceOf(FileStorageException.class).hasNoCause();
            assertThat(fixture.storage.getObject(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY).content())
                    .containsExactly((byte) 'a', (byte) 'b', (byte) 'c');
            assertThat(fixture.requests).extracting(Wire::method).containsExactly("PUT", "GET");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes 0-2/2", "bytes 0-1/3"})
    void refusesMalformed206TotalOrFraming(String contentRange) throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.contentRange = contentRange;
            assertThatThrownBy(() -> fixture.storage.openObjectBounded(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY, 3))
                    .isInstanceOf(FileStorageException.class).hasNoCause();
            assertThat(fixture.requests).hasSize(1);
        }
    }

    @Test
    void readCrossingAbsoluteDeadlineLeavesTheActualCallerArrayUnchanged() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.holdBody = true;
            try (var stream = fixture.storage.openObjectBounded(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY, 3)) {
                byte[] caller = {9, 9, 9, 9, 9};
                var result = new FutureTask<>(() -> stream.read(caller, 1, 3));
                Thread reader = Thread.ofPlatform().daemon().start(result);
                await().atMost(Duration.ofSeconds(3)).until(() -> List.of(reader.getStackTrace()).stream()
                        .anyMatch(frame -> frame.getClassName().equals("sun.security.ssl.SSLSocketInputRecord") && frame.getMethodName().equals("read")));
                fixture.clock.advancePastDeadline();
                fixture.releaseBody.countDown();
                assertThatThrownBy(() -> result.get(3, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(IOException.class);
                assertThat(caller).containsExactly(9, 9, 9, 9, 9);
            }
        }
    }

    @Test
    void bufferedBytesCannotBeReadAfterAbsoluteDeadlineAdvances() throws Exception {
        try (var fixture = new Fixture(200);
             var stream = fixture.storage.openObjectBounded(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY, 3)) {
            assertThat(stream.read()).isEqualTo('a');
            fixture.clock.advancePastDeadline();
            byte[] caller = {9, 9, 9};
            assertThatThrownBy(() -> stream.read(caller)).isInstanceOf(IOException.class).hasNoCause();
            assertThat(caller).containsExactly(9, 9, 9);
        }
    }

    @Test
    void scopedRevokeAndCloseStopNewWireAndAbandonedStreamPhysicallyCloses() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.streamForever = true;
            fixture.credentials.useSeconds = 2;
            var read = fixture.operation(FileStorageOperation.Action.READ);
            try (var stream = fixture.storage.openObjectBounded(EXECUTION, read, KEY, 512)) {
                fixture.credentials.active = false;
                assertThat(stream.read()).isEqualTo(0);
                assertThatThrownBy(() -> fixture.storage.getObject(EXECUTION, read, KEY))
                        .hasMessage("fixture authority denied");
                fixture.storage.close();
                assertThat(fixture.peerClosed.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(stream::read).isInstanceOf(IOException.class).hasNoCause();
            }
            assertThat(fixture.requests).hasSize(1);
        }
    }

    @Test
    void callDeadlineAbortsStalledResponseHeadersWithoutASharedScheduler() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.holdHeaders = true;
            fixture.credentials.useSeconds = 2;
            long start = System.nanoTime();
            assertThatThrownBy(fixture::put).isInstanceOf(FileStorageException.class).hasNoCause();
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isBetween(900L, 4500L);
            assertThat(fixture.requests).hasSize(1);
        }
    }

    @Test
    void signsExactHostAndPrivateUploadHeadersWithinSeparateGrantAtSecondPrecision() throws Exception {
        try (var fixture = new Fixture(200)) {
            Instant ownerExpiry = Instant.now().plusSeconds(200).truncatedTo(ChronoUnit.SECONDS).plusMillis(879);
            fixture.credentials.grant = ownerExpiry.plusSeconds(60);
            var upload = fixture.operation(FileStorageOperation.Action.SIGN_UPLOAD, ownerExpiry);
            var signed = fixture.storage.createPresignedUpload(EXECUTION, upload,
                    new PresignedUploadRequest("FILE", KEY, "text/plain", 3L, SHA, ownerExpiry.plusSeconds(120)));
            assertThat(signed.uploadUrl().getRawPath()).isEqualTo(RAW_PATH);
            assertThat(signed.uploadUrl().getRawAuthority()).isEqualTo(fixture.endpoint.getRawAuthority());
            assertThat(signed.headers()).containsEntry("x-cos-acl", "private")
                    .containsEntry("x-cos-meta-checksum-sha256", SHA).containsEntry("Content-Type", "text/plain");
            assertThat(signed.expiresAt()).isEqualTo(ownerExpiry.truncatedTo(ChronoUnit.SECONDS));
            String auth = parameter(signed.uploadUrl().getRawQuery(), "sign");
            assertThat(parameter(auth, "q-header-list")).contains("host", "x-cos-acl", "x-cos-meta-checksum-sha256");
            assertThat(parameter(signed.uploadUrl().getRawQuery(), "x-cos-security-token")).isEqualTo(TOKEN);
            assertThat(parameter(auth, "q-sign-time").split(";")[1])
                    .isEqualTo(Long.toString(signed.expiresAt().getEpochSecond()));
            var access = fixture.storage.createPresignedAccess(EXECUTION, fixture.operation(FileStorageOperation.Action.SIGN_ACCESS),
                    new PresignedAccessRequest("FILE", KEY, "name.txt", "text/plain", FileAccessAction.DOWNLOAD, ownerExpiry.plusSeconds(120)));
            assertThat(access.url().getRawPath()).isEqualTo(RAW_PATH);
            assertThat(access.expiresAt()).isEqualTo(fixture.credentials.grant.truncatedTo(ChronoUnit.SECONDS));
            assertThat(access.expiresAt()).isAfter(Instant.now().plusSeconds(60));
            fixture.credentials.grant = Instant.now().plusMillis(400);
            assertThatThrownBy(() -> fixture.storage.createPresignedAccess(EXECUTION, fixture.operation(FileStorageOperation.Action.SIGN_ACCESS),
                    new PresignedAccessRequest("FILE", KEY, "name.txt", "text/plain", FileAccessAction.DOWNLOAD, ownerExpiry)))
                    .isInstanceOf(FileStorageException.class);
            assertThat(fixture.requests).isEmpty();
        }
    }

    @Test
    void rejectsMismatchedOwnerTargetActionRawKeyAndUploadIdentityBeforeAdmission() throws Exception {
        try (var fixture = new Fixture(200)) {
            assertThatThrownBy(() -> fixture.storage.deleteObject(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY))
                    .isInstanceOf(FileStorageException.class);
            assertThatThrownBy(() -> fixture.storage.getObject(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), KEY.replace("%", "%25")))
                    .isInstanceOf(FileStorageException.class);
            var altered = new Target(1L, "COS", "different-1250000000", fixture.endpoint.toString(), "ap-hongkong", null);
            var proof = fixture.operation(FileStorageOperation.Action.READ);
            var different = new FileStorageOperation(proof.action(), proof.execution(), proof.identity(), altered, null);
            assertThatThrownBy(() -> fixture.storage.getObject(EXECUTION, different, KEY)).isInstanceOf(FileStorageException.class);
            assertThatThrownBy(() -> fixture.storage.putObject(EXECUTION, fixture.operation(FileStorageOperation.Action.WRITE),
                    new PutObjectRequest("WRONG", KEY, "text/plain", 3L, SHA, new ByteArrayInputStream(new byte[3]))))
                    .isInstanceOf(FileStorageException.class);
            assertThat(fixture.credentials.uses).hasValue(0);
            assertThat(fixture.requests).isEmpty();
        }
    }

    @Test
    void classpathResourcesUseLocalReadAndStatWithoutAdmissionOrWire() throws Exception {
        try (var fixture = new Fixture(200)) {
            String resource = "classpath:static/brand/test-logo.png";
            var full = fixture.storage.getObject(null, null, resource);
            var stat = fixture.storage.getObjectMetadata(null, null, resource);
            assertThat(full.content()).isNotEmpty();
            assertThat(full.contentType()).isEqualTo("image/png");
            assertThat(stat.sizeBytes()).isEqualTo((long) full.content().length);
            assertThat(stat.checksumSha256()).isEqualTo(full.checksumSha256());
            assertThatThrownBy(() -> fixture.storage.getObjectBounded(EXECUTION, fixture.operation(FileStorageOperation.Action.READ), resource, 1024))
                    .isInstanceOf(FileStorageException.class);
            assertThat(fixture.credentials.uses).hasValue(0);
            assertThat(fixture.requests).isEmpty();
        }
    }

    @Test
    void predecessorCosTargetUsesTheSdkRegionalBucketHost() throws Exception {
        var properties = new FileProperties();
        properties.getStorage().setEndpoint("http://127.0.0.1:9000");
        properties.getStorage().setBucket(BUCKET);
        properties.getStorage().setRegion("ap-hongkong");
        properties.getStorage().setAccessKey(SECRET_ID);
        properties.getStorage().setSecretKey(SECRET);
        var legacy = new FileStorageAutoConfiguration().fileTencentCosClient(properties);
        try {
            var resolved = ManagedTencentCosObjectStorage.legacyRegionalEndpoint(BUCKET, "ap-hongkong");
            assertThat(resolved).isEqualTo(URI.create("https://fixture-1250000000.cos.ap-hongkong.myqcloud.com"));
            var url = legacy.generatePresignedUrl(BUCKET, KEY, Date.from(Instant.now().plusSeconds(90))).toURI();
            assertThat(url.getRawAuthority()).isEqualTo(resolved.getRawAuthority());
            assertThat(url.getRawPath()).isEqualTo(RAW_PATH);
        } finally {
            legacy.shutdown();
        }
    }

    private static String parameter(String value, String name) {
        return List.of(value.split("&")).stream().filter(entry -> entry.startsWith(name + "="))
                .map(entry -> URLDecoder.decode(entry.substring(name.length() + 1), UTF_8)).findFirst().orElseThrow();
    }

    private record Wire(String method, URI uri, Headers headers, String body) { }

    private static final class Fixture implements AutoCloseable {
        final HttpsServer server;
        final HttpsServer redirect;
        final URI endpoint;
        final Target target;
        final TestCredentials credentials = new TestCredentials();
        final FixtureClock clock = new FixtureClock();
        final ManagedTencentCosObjectStorage storage;
        final List<Wire> requests = new CopyOnWriteArrayList<>();
        final AtomicInteger redirects = new AtomicInteger();
        final CountDownLatch peerClosed = new CountDownLatch(1);
        final CountDownLatch stop = new CountDownLatch(1);
        volatile boolean streamForever;
        final CountDownLatch releaseBody = new CountDownLatch(1);
        volatile boolean holdHeaders;
        volatile boolean holdBody;
        volatile boolean sseCustomer;
        volatile String etag = ABC_ETAG;
        volatile String body = "abc";
        volatile String contentRange = "bytes 0-2/3";

        Fixture(int status) throws Exception {
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
            endpoint = URI.create("https://127.0.0.1:" + server.getAddress().getPort());
            target = new Target(1L, "COS", BUCKET, endpoint.toString(), "ap-hongkong", null);
            String previousStore = System.setProperty("javax.net.ssl.trustStore", keyStorePath.toString());
            String previousPassword = System.setProperty("javax.net.ssl.trustStorePassword", "changeit");
            try {
                storage = new ManagedTencentCosObjectStorage(target, credentials, clock);
            } finally {
                restore("javax.net.ssl.trustStore", previousStore);
                restore("javax.net.ssl.trustStorePassword", previousPassword);
            }
            redirect = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            redirect.setHttpsConfigurator(new HttpsConfigurator(serverTls));
            redirect.createContext("/", exchange -> {
                redirects.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            redirect.start();
            server.createContext("/", exchange -> {
                try {
                    requests.add(new Wire(exchange.getRequestMethod(), exchange.getRequestURI(),
                            exchange.getRequestHeaders(), new String(exchange.getRequestBody().readAllBytes(), UTF_8)));
                    if (holdHeaders) {
                        try { stop.await(6, TimeUnit.SECONDS); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                    }
                    if (status < 0) return;
                    if (status == 307) exchange.getResponseHeaders().set("Location", "https://127.0.0.1:" + redirect.getAddress().getPort() + "/trap");
                    if (status == 503) exchange.getResponseHeaders().set("Retry-After", "0");
                    exchange.getResponseHeaders().set("Content-Type", "text/plain");
                    exchange.getResponseHeaders().set("x-cos-meta-checksum-sha256", SHA);
                    if (etag != null) exchange.getResponseHeaders().set("ETag", etag);
                    if (sseCustomer) {
                        exchange.getResponseHeaders().set("x-cos-server-side-encryption-customer-algorithm", "AES256");
                        exchange.getResponseHeaders().set("x-cos-server-side-encryption-customer-key-MD5", "synthetic");
                    }
                    if (status != 200) {
                        byte[] unsafe = (SECRET_ID + " " + SECRET + " " + TOKEN + " " + KEY).getBytes(UTF_8);
                        exchange.sendResponseHeaders(status, unsafe.length);
                        exchange.getResponseBody().write(unsafe);
                    } else if (exchange.getRequestMethod().equals("GET")) {
                        int response = exchange.getRequestHeaders().containsKey("Range") ? 206 : 200;
                        if (response == 206) exchange.getResponseHeaders().set("Content-Range", contentRange);
                        if (streamForever) {
                            exchange.sendResponseHeaders(response, 0);
                            try {
                                var bytes = new byte[64 * 1024];
                                while (stop.getCount() != 0) exchange.getResponseBody().write(bytes);
                            } catch (IOException closed) { peerClosed.countDown(); }
                        } else {
                            exchange.sendResponseHeaders(response, 3);
                            if (holdBody) {
                                try { releaseBody.await(6, TimeUnit.SECONDS); }
                                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                            }
                            exchange.getResponseBody().write(body.getBytes(UTF_8));
                        }
                    } else {
                        if (exchange.getRequestMethod().equals("HEAD")) exchange.getResponseHeaders().set("Content-Length", "3");
                        exchange.sendResponseHeaders(200, -1);
                    }
                } finally { exchange.close(); }
            });
            server.start();
        }

        private static void restore(String property, String previous) {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }

        FileStorageOperation operation(FileStorageOperation.Action action) {
            return operation(action, null);
        }

        FileStorageOperation operation(FileStorageOperation.Action action, Instant ownerExpiry) {
            var identity = new StorageWriteObligation.Identity(1L, 11L, 22L, 3L, 4L, 1L, KEY, "FILE", "FIXTURE", "1", "SOURCE",
                    "text/plain", 3L, SHA, ownerExpiry == null ? StorageWriteObligation.Mode.DIRECT : StorageWriteObligation.Mode.PRESIGNED,
                    ownerExpiry, null);
            return new FileStorageOperation(action, StorageWriteObligation.Execution.from(CONTEXT), identity, target, null);
        }

        void put() {
            storage.putObject(EXECUTION, operation(FileStorageOperation.Action.WRITE),
                    new PutObjectRequest("FILE", KEY, "text/plain", 3L, SHA, new ByteArrayInputStream("abc".getBytes(UTF_8))));
        }

        @Override public void close() {
            stop.countDown();
            releaseBody.countDown();
            storage.close();
            server.stop(0);
            redirect.stop(0);
        }
    }

    private static final class FixtureClock extends Clock {
        private final AtomicReference<Instant> override = new AtomicReference<>();

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return override.get() == null ? Instant.now() : override.get(); }

        void advancePastDeadline() { override.set(Instant.now().plusSeconds(120)); }
    }

    private static final class TestCredentials implements StorageManagedCredentialPort {
        Instant grant = Instant.now().plusSeconds(600);
        int useSeconds = 60;
        boolean active = true;
        final AtomicInteger uses = new AtomicInteger();

        @Override public Lease authorize(StorageCredentialExecution execution, FileStorageOperation operation, Target target) {
            return new Lease() {
                @Override public Generation generation() { return new Generation(10L, 1, 1, 1); }
                @Override public <T> T withAws(AwsUse<T> callback) { throw new AssertionError("wrong native scheme"); }
                @Override public <T> T withTencent(TencentUse<T> callback) {
                    if (!active) throw new IllegalStateException("fixture authority denied");
                    uses.incrementAndGet();
                    char[] secret = SECRET.toCharArray();
                    char[] token = TOKEN.toCharArray();
                    try { return callback.use(SECRET_ID, secret, token, new Validity(Instant.now().plusSeconds(useSeconds), grant)); }
                    finally {
                        java.util.Arrays.fill(secret, '\0');
                        java.util.Arrays.fill(token, '\0');
                    }
                }
            };
        }
    }
}
