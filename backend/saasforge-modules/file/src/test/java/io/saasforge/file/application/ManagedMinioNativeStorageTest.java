package io.saasforge.file.application;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.file.adapter.storage.minio.ManagedMinioObjectStorage;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import okhttp3.Dns;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedMinioNativeStorageTest {
    static final String SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    static final String KEY = "raw/space +%中文.txt";
    static final SecurityContext CONTEXT = SecurityContext.systemExecution(
            new TenantContext(11L, "test", "TEST", "Test", 1), new AppContext(22L, "test", "Test", 1),
            "test", "owned-native-fixture");
    // Fixture only. Real session/Job authority is exercised separately in the SaaSForgeApplication PG test.
    static final StorageCredentialExecution EXECUTION = new StorageCredentialExecution.Session(CONTEXT);

    @Test void officialSdkPutUsesExactRawKeyRegionChecksumAndSessionToken() throws Exception {
        try (var f = new Fixture(200)) {
            f.storage.putObject(EXECUTION, f.operation(FileStorageOperation.Action.WRITE), f.put());
            assertThat(f.requests).hasSize(1);
            var seen = f.requests.getFirst();
            assertThat(seen.path).isEqualTo("/owned-native/raw/space%20%2B%25%E4%B8%AD%E6%96%87.txt");
            assertThat(seen.authorization).contains("synthetic-id/").contains("/sdk-region/s3/aws4_request");
            assertThat(seen.token).isEqualTo("synthetic-session-token");
            assertThat(seen.checksum).isEqualTo(SHA);
            assertThat(seen.bytes).isEqualTo("abc".getBytes());
        }
    }

    @Test void retryAfterZeroCannotReplayAnAmbiguousMutation() throws Exception {
        try (var f = new Fixture(503)) {
            assertThatThrownBy(() -> f.storage.putObject(EXECUTION, f.operation(FileStorageOperation.Action.WRITE), f.put()))
                    .isInstanceOf(FileStorageException.class);
            assertThat(f.requests).hasSize(1);
        }
    }

    @Test void redirectCannotDispatchASecondMutation() throws Exception {
        try (var f = new Fixture(307)) {
            assertThatThrownBy(() -> f.storage.putObject(EXECUTION, f.operation(FileStorageOperation.Action.WRITE), f.put()))
                    .isInstanceOf(FileStorageException.class);
            assertThat(f.requests).hasSize(1);
        }
    }

    @Test void boundedReadUsesIndependentRegionRawPathAndRejectsOversize() throws Exception {
        try (var f = new Fixture(200)) {
            var read = f.operation(FileStorageOperation.Action.READ);
            var result = f.storage.getObjectBounded(EXECUTION, read, KEY, 3);
            assertThat(result.content()).isEqualTo("abc".getBytes());
            assertThat(result.checksumSha256()).isEqualTo(SHA);
            assertThat(f.requests.getFirst().range).isEqualTo("bytes=0-3");
            assertThat(java.net.URLDecoder.decode(f.requests.getFirst().query, java.nio.charset.StandardCharsets.UTF_8))
                    .contains("/native-region/s3/aws4_request").contains("X-Amz-Security-Token=synthetic-session-token");
            assertThatThrownBy(() -> f.storage.getObjectBounded(EXECUTION, read, KEY, 2)).isInstanceOf(FileStorageException.class);
            assertThat(f.requests).hasSize(2);
        }
    }

    @Test void normalReadStatAndDeleteUseTheSdkRegion() throws Exception {
        try (var f = new Fixture(200)) {
            var metadata = f.storage.getObjectMetadata(EXECUTION, f.operation(FileStorageOperation.Action.STAT), KEY);
            assertThat(metadata.sizeBytes()).isEqualTo(3L);
            assertThat(metadata.checksumSha256()).isEqualTo(SHA);
            assertThat(f.storage.getObject(EXECUTION, f.operation(FileStorageOperation.Action.READ), KEY).content()).isEqualTo("abc".getBytes());
            f.storage.deleteObject(EXECUTION, f.operation(FileStorageOperation.Action.DELETE), KEY);
            assertThat(f.requests).hasSize(4).allSatisfy(seen -> assertThat(seen.authorization).contains("/sdk-region/s3/aws4_request"));
        }
    }

    @Test void signaturesUseGrantExpiryRatherThanSixtySecondMaterialPermit() throws Exception {
        try (var f = new Fixture(200)) {
            f.credentials.materialExpiry = Instant.now().plusSeconds(181);
            var response = f.storage.createPresignedAccess(EXECUTION, f.operation(FileStorageOperation.Action.SIGN_ACCESS),
                    new io.saasforge.file.port.PresignedAccessRequest("FILE", KEY, "test", "text/plain", FileAccessAction.DOWNLOAD, Instant.now().plusSeconds(600)));
            assertThat(response.expiresAt()).isAfter(Instant.now().plusSeconds(120)).isBeforeOrEqualTo(f.credentials.materialExpiry);
            assertThat(response.url().getRawPath()).isEqualTo("/owned-native/raw/space%20%2B%25%E4%B8%AD%E6%96%87.txt");
            assertThat(f.requests).isEmpty();
            f.credentials.materialExpiry = Instant.now().plusMillis(400);
            assertThatThrownBy(() -> f.storage.createPresignedAccess(EXECUTION, f.operation(FileStorageOperation.Action.SIGN_ACCESS),
                    new io.saasforge.file.port.PresignedAccessRequest("FILE", KEY, "test", "text/plain", FileAccessAction.DOWNLOAD, Instant.now().plusSeconds(600))))
                    .isInstanceOf(FileStorageException.class);
            assertThat(f.requests).isEmpty();
        }
    }

    @Test void uploadUrlCannotExceedTheOriginalOwnerWindow() throws Exception {
        try (var f = new Fixture(200)) {
            Instant until = Instant.now().plusSeconds(121);
            var original = f.operation(FileStorageOperation.Action.SIGN_UPLOAD);
            var old = original.identity();
            var id = new StorageWriteObligation.Identity(old.obligationId(), old.ownerTenantId(), old.sourceAppId(), old.fileId(), old.bindingId(),
                    old.targetRevisionId(), KEY, "FILE", "FIXTURE", "1", "SOURCE", "text/plain", 3L, SHA,
                    StorageWriteObligation.Mode.PRESIGNED, until, null);
            var operation = new FileStorageOperation(FileStorageOperation.Action.SIGN_UPLOAD, original.execution(), id, f.target, null);
            var response = f.storage.createPresignedUpload(EXECUTION, operation,
                    new io.saasforge.file.port.PresignedUploadRequest("FILE", KEY, "text/plain", 3L, SHA, until.plusSeconds(600)));
            assertThat(response.expiresAt()).isBeforeOrEqualTo(until).isAfter(Instant.now().plusSeconds(60));
            assertThat(f.requests).isEmpty();
        }
    }

    @Test void deniedExpiredOrWrongTargetNeverStartsWire() throws Exception {
        try (var f = new Fixture(200)) {
            var op = f.operation(FileStorageOperation.Action.WRITE);
            var alternate = new Target(2L, "MINIO", f.target.bucket(), f.target.endpoint(), "other-region", "native-region");
            var wrong = new FileStorageOperation(FileStorageOperation.Action.WRITE, op.execution(), op.identity(), alternate, null);
            assertThatThrownBy(() -> f.storage.putObject(EXECUTION, wrong, f.put())).isInstanceOf(FileStorageException.class);
            assertThat(f.credentials.uses).isZero();
            f.credentials.materialExpiry = Instant.now().minusSeconds(1);
            assertThatThrownBy(() -> f.storage.putObject(EXECUTION, op, f.put())).hasMessageContaining("fixture authority denied");
            assertThat(f.requests).isEmpty();
            assertThat(f.storage.getObject(null, null, "classpath:/static/brand/test-logo.png").content()).isNotEmpty();
            assertThat(f.credentials.uses).isZero();
        }
    }

    @Test void admittedStreamDrainsAfterRevokeButNoNewUseStarts() throws Exception {
        try (var f = new Fixture(200)) {
            var op = f.operation(FileStorageOperation.Action.READ);
            try (var stream = f.storage.openObjectBounded(EXECUTION, op, KEY, 3)) {
                f.credentials.active = false;
                assertThatThrownBy(() -> f.storage.openObjectBounded(EXECUTION, op, KEY, 3)).hasMessageContaining("fixture authority denied");
                f.storage.close();
                assertThat(stream.readAllBytes()).isEqualTo("abc".getBytes());
                assertThatThrownBy(() -> stream.read()).isInstanceOf(java.io.IOException.class);
            }
            assertThat(f.requests).hasSize(1);
        }
    }

    @Test void abandonedStreamIsPhysicallyClosedAtItsFixedDeadline() throws Exception {
        try (var f = new Fixture(200)) {
            f.delayScheduler();
            f.credentials.useSeconds = 2;
            f.streamForever = true;
            try (var stream = f.storage.openObjectBounded(EXECUTION, f.operation(FileStorageOperation.Action.READ), KEY, 3)) {
                assertThat(f.peerClosed.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> stream.read()).isInstanceOf(java.io.IOException.class);
                f.streamForever = false;
                // The same adapter still permits an independently admitted new generation.
                assertThat(f.storage.getObjectBounded(EXECUTION, f.operation(FileStorageOperation.Action.READ), KEY, 3).content()).hasSize(3);
            }
        }
    }

    @Test void sdkResponseWaitUsesThePermitDeadlineEvenWhenSchedulerIsDelayed() throws Exception {
        try (var f = new Fixture(200); var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            f.delayScheduler();
            f.credentials.useSeconds = 2;
            f.stallPutResponse = true;
            var write = requests.submit(() -> {
                assertThatThrownBy(() -> f.storage.putObject(EXECUTION, f.operation(FileStorageOperation.Action.WRITE), f.put()))
                        .isInstanceOf(FileStorageException.class);
            });
            try {
                assertThat(f.responseWaiting.await(3, TimeUnit.SECONDS)).isTrue();
                write.get(4, TimeUnit.SECONDS);
                assertThat(f.requests).hasSize(1);
            } finally {
                f.releaseResponse.countDown();
            }
        }
    }

    @Test void alreadyBufferedBytesAreRefusedAfterTheWallClockDeadline() throws Exception {
        try (var f = new Fixture(200)) {
            f.delayScheduler();
            f.credentials.useSeconds = 3;
            try (var stream = f.storage.openObjectBounded(EXECUTION, f.operation(FileStorageOperation.Action.READ), KEY, 3)) {
                assertThat(stream.read()).isEqualTo('a');
                f.clockAdvanceSeconds.set(4);
                assertThatThrownBy(stream::read).isInstanceOf(IOException.class);
            }
        }
    }

    @Test void crossingTheDeadlineDuringReadDoesNotExposeBytesInTheCallerBuffer() throws Exception {
        try (var f = new Fixture(200); var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            f.delayScheduler();
            f.credentials.useSeconds = 5;
            f.stallGetBody = true;
            try (var stream = f.storage.openObjectBounded(EXECUTION, f.operation(FileStorageOperation.Action.READ), KEY, 3)) {
                assertThat(stream.read()).isEqualTo('a');
                assertThat(f.responseWaiting.await(3, TimeUnit.SECONDS)).isTrue();
                byte[] callerBuffer = new byte[2];
                var read = requests.submit(() -> assertThatThrownBy(() -> stream.read(callerBuffer)).isInstanceOf(IOException.class));
                try {
                    f.clockObserved.await(1, TimeUnit.SECONDS);
                    f.clockAdvanceSeconds.set(6);
                    f.releaseResponse.countDown();
                    read.get(3, TimeUnit.SECONDS);
                    assertThat(callerBuffer).containsExactly(0, 0);
                } finally {
                    f.releaseResponse.countDown();
                }
            }
        }
    }

    @Test void timedOutLookupsThatIgnoreInterruptionShareEightSlotsAcrossOperations() throws Exception {
        var lookupStarted = new CountDownLatch(8);
        var releaseLookups = new CountDownLatch(1);
        var lookups = new AtomicInteger();
        InetAddress loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        Dns stalled = hostname -> {
            lookups.incrementAndGet();
            lookupStarted.countDown();
            for (;;) {
                try {
                    releaseLookups.await();
                    return List.of(loopback);
                } catch (InterruptedException ignored) {
                    // Simulate the native resolver continuing after the caller has timed out.
                }
            }
        };
        try (var f = new Fixture(200, stalled); var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            var stat = f.operation(FileStorageOperation.Action.STAT);
            Runnable call = () -> assertThatThrownBy(() -> f.storage.getObjectMetadata(EXECUTION, stat, KEY))
                    .isInstanceOf(FileStorageException.class);
            try {
                var initial = IntStream.range(0, 8).mapToObj(index -> requests.submit(call)).toList();
                assertThat(lookupStarted.await(5, TimeUnit.SECONDS)).isTrue();
                for (var result : initial) {
                    result.get(4, TimeUnit.SECONDS);
                }
                call.run();
                assertThat(lookups).hasValue(8);
            } finally {
                releaseLookups.countDown();
            }
        }
    }

    @Test void lostResponseDoesNotReplayCompletedRequestBody() throws Exception {
        try (var f = new Fixture(0)) {
            assertThatThrownBy(() -> f.storage.putObject(EXECUTION, f.operation(FileStorageOperation.Action.WRITE), f.put()))
                    .isInstanceOf(FileStorageException.class).hasCause(null);
            assertThat(f.requests).hasSize(1);
        }
    }

    @Test void sdkEmbeddedMultipartErrorCannotReplayCompletion() throws Exception {
        try (var f = new Fixture(200)) {
            f.multipartError = true;
            byte[] content = new byte[6 * 1024 * 1024];
            String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
            var original = f.operation(FileStorageOperation.Action.WRITE);
            var id = new StorageWriteObligation.Identity(1L, 11L, 22L, 3L, 4L, 1L, KEY, "FILE", "FIXTURE", "1", "SOURCE",
                    "application/octet-stream", (long) content.length, digest, StorageWriteObligation.Mode.DIRECT, null, null);
            var operation = new FileStorageOperation(FileStorageOperation.Action.WRITE, original.execution(), id, f.target, null);
            assertThatThrownBy(() -> f.storage.putObject(EXECUTION, operation,
                    new PutObjectRequest("FILE", KEY, "application/octet-stream", (long) content.length, digest, new ByteArrayInputStream(content))))
                    .isInstanceOf(FileStorageException.class);
            assertThat(f.requests.stream().filter(seen -> "POST".equals(seen.method) && "uploadId=owned-upload".equals(seen.query)).count()).isEqualTo(1);
            assertThat(f.requests.stream().filter(seen -> "PUT".equals(seen.method)).count()).isEqualTo(2);
        }
    }

    record Seen(String method, String path, String authorization, String token, String checksum, byte[] bytes, String range, String query) { }
    static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final List<Seen> requests = new CopyOnWriteArrayList<>();
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        final Target target;
        final ManagedMinioObjectStorage storage;
        final TestCredentials credentials = new TestCredentials();
        volatile boolean streamForever;
        volatile boolean multipartError;
        volatile boolean stallGetBody;
        volatile boolean stallPutResponse;
        final CountDownLatch peerClosed = new CountDownLatch(1);
        final CountDownLatch responseWaiting = new CountDownLatch(1);
        final CountDownLatch releaseResponse = new CountDownLatch(1);
        final CountDownLatch releaseScheduler = new CountDownLatch(1);
        final CountDownLatch clockObserved = new CountDownLatch(1);
        final AtomicLong clockAdvanceSeconds = new AtomicLong();

        Fixture(int status) throws Exception {
            this(status, null);
        }

        Fixture(int status, Dns resolver) throws Exception {
            scheduler.setPoolSize(1); scheduler.setRemoveOnCancelPolicy(true); scheduler.initialize();
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                var h = exchange.getRequestHeaders();
                requests.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(), h.getFirst("Authorization"),
                        h.getFirst("X-Amz-Security-Token"), h.getFirst("X-Amz-Meta-Checksum-Sha256"),
                        exchange.getRequestBody().readAllBytes(), h.getFirst("Range"), exchange.getRequestURI().getRawQuery()));
                if (multipartError && "POST".equals(exchange.getRequestMethod())) {
                    String xml = exchange.getRequestURI().getRawQuery().contains("uploads")
                            ? "<InitiateMultipartUploadResult><Bucket>owned-native</Bucket><Key>key</Key><UploadId>owned-upload</UploadId></InitiateMultipartUploadResult>"
                            : "<Error><Code>InternalError</Code><Message>Controlled ambiguous completion</Message></Error>";
                    byte[] body = xml.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/xml");
                    exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close(); return;
                }
                exchange.getResponseHeaders().set("ETag", "\"fixture-etag\"");
                exchange.getResponseHeaders().set("Retry-After", "0");
                exchange.getResponseHeaders().set("Location", "/redirected");
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.getResponseHeaders().set("x-amz-meta-checksum-sha256", SHA);
                if (status == 0) { exchange.close(); return; }
                if ("PUT".equals(exchange.getRequestMethod()) && stallPutResponse) {
                    responseWaiting.countDown();
                    await(releaseResponse);
                }
                if (exchange.getRequestMethod().equals("GET") && status == 200) {
                    if (streamForever) {
                        exchange.sendResponseHeaders(206, 0);
                        try {
                            while (streamForever) {
                                exchange.getResponseBody().write(new byte[65536]);
                                exchange.getResponseBody().flush();
                            }
                        } catch (java.io.IOException closed) { peerClosed.countDown(); }
                    } else {
                        exchange.sendResponseHeaders(206, 3);
                        if (stallGetBody) {
                            exchange.getResponseBody().write('a');
                            exchange.getResponseBody().flush();
                            responseWaiting.countDown();
                            await(releaseResponse);
                            exchange.getResponseBody().write("bc".getBytes());
                        } else {
                            exchange.getResponseBody().write("abc".getBytes());
                        }
                    }
                } else if (exchange.getRequestMethod().equals("HEAD")) {
                    exchange.getResponseHeaders().set("Content-Length", "3");
                    exchange.getResponseHeaders().set("Last-Modified", "Tue, 10 Nov 2026 00:00:00 GMT");
                    exchange.sendResponseHeaders(200, -1);
                } else exchange.sendResponseHeaders(status, -1);
                exchange.close();
            });
            server.start();
            String endpoint = resolver == null ? "http://127.0.0.1:" + server.getAddress().getPort()
                    : "https://owned-dns-fixture.test:" + server.getAddress().getPort();
            target = new Target(1L, "MINIO", "owned-native", endpoint, "sdk-region", "native-region");
            var clock = new Clock() {
                @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
                @Override public Clock withZone(ZoneId zone) { return Clock.system(zone); }
                @Override public Instant instant() {
                    Instant now = Instant.now().plusSeconds(clockAdvanceSeconds.get());
                    if (Thread.currentThread().isVirtual() && stallGetBody) clockObserved.countDown();
                    return now;
                }
            };
            storage = new ManagedMinioObjectStorage(target, credentials, clock, scheduler, resolver == null ? Dns.SYSTEM : resolver);
        }
        void delayScheduler() throws InterruptedException {
            var started = new CountDownLatch(1);
            scheduler.schedule(() -> {
                started.countDown();
                await(releaseScheduler);
            }, Instant.now());
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
        }
        private static void await(CountDownLatch latch) {
            try { latch.await(); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        FileStorageOperation operation(FileStorageOperation.Action action) {
            var id = new StorageWriteObligation.Identity(1L, 11L, 22L, 3L, 4L, 1L, KEY, "FILE", "FIXTURE", "1", "SOURCE",
                    "text/plain", 3L, SHA, StorageWriteObligation.Mode.DIRECT, null, null);
            return new FileStorageOperation(action, StorageWriteObligation.Execution.from(CONTEXT), id, target, null);
        }
        PutObjectRequest put() { return new PutObjectRequest("FILE", KEY, "text/plain", 3L, SHA, new ByteArrayInputStream("abc".getBytes())); }
        @Override public void close() {
            releaseResponse.countDown();
            releaseScheduler.countDown();
            storage.close();
            server.stop(0);
            scheduler.shutdown();
        }
    }
    static final class TestCredentials implements StorageManagedCredentialPort {
        Instant materialExpiry = Instant.now().plusSeconds(300);
        boolean active = true;
        int useSeconds = 60;
        int uses;
        @Override public Lease authorize(StorageCredentialExecution execution, FileStorageOperation operation, Target target) {
            return new Lease() {
                @Override public Generation generation() { return new Generation(10L, 1, 1, 1); }
                @Override public <T> T withAws(AwsUse<T> callback) {
                    if (!active || !materialExpiry.isAfter(Instant.now())) throw new IllegalStateException("fixture authority denied");
                    uses++;
                    char[] secret = "synthetic-secret".toCharArray(); char[] token = "synthetic-session-token".toCharArray();
                    try { return callback.use("synthetic-id", secret, token, new Validity(Instant.now().plusSeconds(useSeconds), materialExpiry)); }
                    finally { java.util.Arrays.fill(secret, '\0'); java.util.Arrays.fill(token, '\0'); }
                }
                @Override public <T> T withTencent(TencentUse<T> callback) { throw new AssertionError("wrong native scheme"); }
            };
        }
    }
}
