package io.saasforge.metadatarelease.adapter.http;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseTargetIdentityConflictException;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpReleaseTransportTest {

    private final PortableArtifactJson json = new PortableArtifactJson();
    private HttpServer server;

    @Test
    void anAuthorityCannotSubstituteAnIdentityResponseWithoutDispatchingTheExactRequest() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            respond(exchange, 200, identity("target-test", "app-a"));
        });
        server.start();
        var transport = new HttpReleaseTransport((execution, request, timeout, send) ->
                new io.saasforge.common.http.BoundedPinnedHttpTransport.Response(200, Map.of(),
                        identity("target-test", "app-a").getBytes(StandardCharsets.UTF_8)),
                Duration.ofSeconds(2), Duration.ofSeconds(2), 1024, true);

        assertThatThrownBy(() -> transport.identify(execution())).hasMessage("METADATA_RELEASE_TARGET_PERMIT_INVALID");
        assertThat(calls).hasValue(0);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "2")
    void aReceiverWithoutTheGuardedProtocolNeverReceivesAMutation(String obsoleteVersion) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var mutations = new AtomicInteger();
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange -> {
            if (obsoleteVersion != null) exchange.getResponseHeaders().set("X-Metadata-Release-Protocol", obsoleteVersion);
            byte[] body = identity("target-test", "app-a").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange -> {
            mutations.incrementAndGet();
            respond(exchange, 400, "{}");
        });
        server.createContext("/api/v1/metadata-releases/receiver/bundles", exchange -> {
            mutations.incrementAndGet();
            respond(exchange, 400, "{}");
        });
        server.start();
        assertThatThrownBy(() -> transport(true, "receiver-key").push(execution(), bundle(), "old-version"))
                .hasMessage("METADATA_RELEASE_RECEIVER_PROTOCOL_UNSUPPORTED");
        assertThat(mutations).hasValue(0);
    }

    @Test
    void retainsTheVerifiedAddressAcrossIdentityAndEffect() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var resolutions = new AtomicInteger();
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 200, identity("target-test", "app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("X-Metadata-Release-Environment")).isEqualTo("dGFyZ2V0LXRlc3Q");
            assertThat(exchange.getRequestHeaders().getFirst("X-Metadata-Release-App")).isEqualTo("YXBwLWE");
            assertThat(exchange.getRequestHeaders().getFirst("X-Metadata-Release-Protocol")).isEqualTo("2.1");
            respond(exchange, 200, receipt("target-test", "701", "RECEIVED", "pinned-address"));
        });
        server.start();
        var transport = new HttpReleaseTransport(authority("receiver-key"),
                new io.saasforge.common.http.BoundedPinnedHttpTransport(), Duration.ofSeconds(1), Duration.ofSeconds(2),
                1024 * 1024, true, (host, deadline) -> {
                    int attempt = resolutions.incrementAndGet();
                    return List.of(java.net.InetAddress.getByName(attempt == 1 ? "127.0.0.1" : "127.0.0.2"));
                });
        assertThat(transport.push(execution(), bundle(), "pinned-address").installationId()).isEqualTo(701L);
        assertThat(resolutions).hasValue(1);
    }

    @Test
    void limitsChunkedResponsesBeforeBufferingAnUnboundedBody() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var output = exchange.getResponseBody()) {
                byte[] chunk = new byte[8192];
                for (int i = 0; i < 128; i++) output.write(chunk);
            } catch (IOException disconnected) {
                // The client must cancel once its response quota is exhausted.
            }
        });
        server.start();
        assertThatThrownBy(() -> transport( true, "receiver-key")
                .identify(execution()))
                .hasMessage("METADATA_RELEASE_TARGET_RESPONSE_TOO_LARGE");
    }

    @Test
    void bodyDeadlineIncludesAnIncompleteChunkedResponse() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var output = exchange.getResponseBody()) {
                output.write('{');
                output.flush();
                Thread.sleep(400);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var transport = new HttpReleaseTransport(authority("receiver-key"),
                Duration.ofSeconds(1), Duration.ofMillis(100), 16 * 1024 * 1024, true);
        long started = System.nanoTime();
        assertThatThrownBy(() -> transport.identify(execution()))
                .hasMessage("METADATA_RELEASE_TARGET_DELIVERY_UNCERTAIN");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(350));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"success\":false,\"success\":true,\"data\":{\"targetEnvironmentId\":\"target-test\",\"targetAppCode\":\"app-a\"}}",
            "{\"success\":true,\"data\":{\"targetEnvironmentId\":\"target-test\",\"targetAppCode\":\"app-a\"}} {}"
    })
    void rejectsAmbiguousJsonAcknowledgements(String body) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange -> respond(exchange, 200, body));
        server.start();
        assertThatThrownBy(() -> transport( true, "receiver-key")
                .identify(execution()))
                .hasMessage("METADATA_RELEASE_TARGET_IDENTITY_INVALID");
    }

    @Test
    void sendsAttachmentAsSeparateRawBoundedBodyWithExactReceiptIdentity() throws Exception {
        byte[] bytes = new byte[] {1,2,3,4};
        var descriptor = new io.saasforge.metadatarelease.core.model.PortableAttachment("source", "SOURCE_DOCUMENT", "test.pdf",
                "application/pdf", bytes.length, io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
        var source = bundle().roots().getFirst();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/metadata-releases/receiver/identity",exchange -> respond(exchange,200,identity("target-test","app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/installations/9007199254740993/attachments/",exchange -> {
            assertThat(exchange.getRequestURI().getPath()).endsWith(source.portableDigest()+"/source");
            assertThat(exchange.getRequestHeaders().getFirst("Content-Type")).isEqualTo("application/octet-stream");
            assertThat(exchange.getRequestHeaders().getFirst("X-Api-Key")).isEqualTo("receiver-key");
            assertThat(exchange.getRequestBody().readAllBytes()).containsExactly(bytes);
            respond(exchange,200,attachmentReceipt(source.portableDigest(),descriptor.checksumSha256()));
        });
        server.start();
        var receipt = transport(true,"receiver-key").pushAttachment(execution(),9007199254740993L,source,descriptor,new java.io.ByteArrayInputStream(bytes),16*1024*1024);
        assertThat(receipt.fileId()).isEqualTo(9007199254740995L);
        assertThat(receipt.checksumSha256()).isEqualTo(descriptor.checksumSha256());
    }

    @Test
    void attachmentRedirectAndMismatchedChecksumNeverBecomeSuccessfulReceipts() throws Exception {
        byte[] bytes = new byte[] {1};
        var descriptor = new io.saasforge.metadatarelease.core.model.PortableAttachment("source","SOURCE_DOCUMENT","test.pdf","application/pdf",1,
                io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
        var source = bundle().roots().getFirst();
        var redirect = new java.util.concurrent.atomic.AtomicBoolean(true);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/metadata-releases/receiver/identity",exchange -> respond(exchange,200,identity("target-test","app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/installations/",exchange -> {
            if (redirect.get()) { exchange.getResponseHeaders().set("Location","/unexpected"); respond(exchange,302,""); }
            else respond(exchange,200,attachmentReceipt(source.portableDigest(),"f".repeat(64)));
        });
        server.start();
        var transport = transport(true,"receiver-key");
        assertThatThrownBy(() -> transport.pushAttachment(execution(),701L,source,descriptor,new java.io.ByteArrayInputStream(bytes),1024))
                .hasMessage("METADATA_RELEASE_TARGET_REDIRECT_REJECTED");
        redirect.set(false);
        assertThatThrownBy(() -> transport.pushAttachment(execution(),701L,source,descriptor,new java.io.ByteArrayInputStream(bytes),1024))
                .hasMessage("METADATA_RELEASE_ATTACHMENT_RECEIPT_MISMATCH");
    }

    private static String attachmentReceipt(String digest,String checksum) {
        return """
                {"success":true,"code":"SUCCESS","message":"success","data":{"artifactDigest":"%s","logicalKey":"source",
                "checksumSha256":"%s","fileId":"9007199254740995","fileCode":"TARGET_FILE","state":"AVAILABLE"},"details":{},"traceId":"test"}
                """.formatted(digest,checksum);
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void resolvesPersistedReceiptAfterPushResponseDisconnects() throws Exception {
        AtomicInteger pushes = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 200, identity("target-test", "app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("X-Api-Key")).isEqualTo("receiver-key");
            assertThat(exchange.getRequestHeaders().getFirst("Idempotency-Key")).isEqualTo("transfer-1");
            exchange.getRequestBody().readAllBytes();
            pushes.incrementAndGet();
            exchange.close();
        });
        server.createContext("/api/v1/metadata-releases/receiver/v2/receipts/transfer-1", exchange ->
                respond(exchange, 200, receipt("target-test", "701", "RECEIVED", "transfer-1")));
        server.start();

        HttpReleaseTransport transport = transport( true, "receiver-key");

        assertThat(transport.push(execution(), bundle(), "transfer-1"))
                .isEqualTo(new ReleaseTransportPort.Receipt(
                        "target-test", 701L, InstallationState.RECEIVED,
                        new ReleaseTransportPort.ReceiptProof("app-a", "transfer-1", bundle().bundleDigest())));
        assertThat(pushes).hasValue(1);
    }

    @Test
    void rejectsChangedTargetIdentityBeforeSendingTheBundle() throws Exception {
        AtomicInteger pushes = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 200, identity("other-environment", "app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange -> {
            pushes.incrementAndGet();
            respond(exchange, 200, receipt("other-environment", "701", "RECEIVED", "transfer-2"));
        });
        server.start();

        assertThatThrownBy(() -> transport( true, "receiver-key")
                .push(execution(), bundle(), "transfer-identity"))
                .isInstanceOf(ReleaseTargetIdentityConflictException.class)
                .satisfies(error -> assertThat(((ReleaseTargetIdentityConflictException) error).errorCode())
                        .isEqualTo("METADATA_RELEASE_TARGET_ENVIRONMENT_MISMATCH"));
        assertThat(pushes).hasValue(0);
    }

    @Test
    void rejectsAnotherAppBeforeSendingTheBundle() throws Exception {
        AtomicInteger pushes = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 200, identity("target-test", "other-app")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange -> {
            pushes.incrementAndGet();
            respond(exchange, 200, receipt("target-test", "701", "RECEIVED", "transfer-1"));
        });
        server.start();

        assertThatThrownBy(() -> transport( true, "receiver-key")
                .push(execution(), bundle(), "transfer-app"))
                .isInstanceOf(ReleaseTargetIdentityConflictException.class)
                .satisfies(error -> assertThat(((ReleaseTargetIdentityConflictException) error).errorCode())
                        .isEqualTo("METADATA_RELEASE_TARGET_APP_MISMATCH"));
        assertThat(pushes).hasValue(0);
    }

    @Test
    void rejectsUnexpectedEnvironmentRedirectsAndMissingCredentials() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 200, identity("target-test", "app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange ->
                respond(exchange, 200, receipt("other-environment", "701", "RECEIVED", "transfer-2")));
        server.start();

        assertThatThrownBy(() -> transport( true, "receiver-key")
                .push(execution(), bundle(), "transfer-2"))
                .isInstanceOf(ReleaseTargetIdentityConflictException.class)
                .satisfies(error -> assertThat(((ReleaseTargetIdentityConflictException) error).errorCode())
                        .isEqualTo("METADATA_RELEASE_TARGET_ENVIRONMENT_MISMATCH"));
        assertThatThrownBy(() -> transport( true, null)
                .lookup(execution(), "transfer-2"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("METADATA_RELEASE_TARGET_CREDENTIAL_UNAVAILABLE");
        assertThatThrownBy(() -> transport( false, "receiver-key")
                .lookup(execution(), "transfer-2"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("METADATA_RELEASE_TARGET_HTTPS_REQUIRED");
    }

    @Test
    void rejectsOversizedBundleBeforeSending() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        HttpReleaseTransport transport = new HttpReleaseTransport(
                authority("receiver-key"),
                Duration.ofSeconds(2), Duration.ofSeconds(2), 32, true);

        assertThatThrownBy(() -> transport.push(execution(), bundle(), "transfer-3"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("METADATA_RELEASE_BUNDLE_SIZE_EXCEEDED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BAD_REQUEST", "METADATA_RELEASE_PERMISSION_DENIED"})
    void explainsCurrentReceiverPermissionRejection(String code) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 200, identity("target-test", "app-a")));
        server.createContext("/api/v1/metadata-releases/receiver/v2/bundles", exchange ->
                respond(exchange, 400, """
                        {"success":false,"code":"%s",
                         "message":"METADATA_RELEASE_PERMISSION_DENIED","data":null,
                         "details":{"private":"receiver-key"},
                         "traceId":"2442b4c1fb28026cf03f128e7f09780b"}
                        """.formatted(code)));
        server.start();

        assertThatThrownBy(() -> transport( true, "receiver-key")
                .push(execution(), bundle(), "transfer-origin"))
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BUSINESS);
                    assertThat(exception.errorCode()).isEqualTo("METADATA_RELEASE_TARGET_REJECTED");
                    assertThat(exception.getMessage()).contains("API Key");
                    assertThat(exception.details()).containsExactlyInAnyOrderEntriesOf(Map.of(
                            "targetHttpStatus", 400,
                            "targetErrorCode", "METADATA_RELEASE_PERMISSION_DENIED",
                            "targetTraceId", "2442b4c1fb28026cf03f128e7f09780b"));
                    assertThat(exception.getCause()).isNull();
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<html>upstream password=receiver-key</html>",
            "{\"success\":false,\"code\":\"UNKNOWN\",\"message\":\"password=receiver-key\",\"traceId\":\"receiver-key\"}"
    })
    void hidesUnrecognizedRemoteResponseContent(String response) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/metadata-releases/receiver/identity", exchange ->
                respond(exchange, 503, response));
        server.start();

        assertThatThrownBy(() -> transport( true, "receiver-key")
                .push(execution(), bundle(), "transfer-unavailable"))
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorCode()).isEqualTo("METADATA_RELEASE_TARGET_REJECTED");
                    assertThat(exception.getMessage()).contains("503").doesNotContain("receiver-key");
                    assertThat(exception.details()).containsExactlyEntriesOf(Map.of("targetHttpStatus", 503));
                    assertThat(exception.getCause()).isNull();
                });
    }

    private HttpReleaseTransport transport(boolean allowLoopbackHttp, String credential) {
        return new HttpReleaseTransport(authority(credential), Duration.ofSeconds(2), Duration.ofSeconds(2),
                1024 * 1024, allowLoopbackHttp);
    }

    private static HttpReleaseTransport.RequestAuthority authority(String credential) {
        return (execution, request, timeout, send) -> send.send(credential, () -> { }, () -> timeout);
    }

    private ReleaseTransportPort.Execution execution() {
        var target = new io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord(91L, 11L,
                "receiver-a", "target-test", "app-a",
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "ACTIVE", 0);
        return new ReleaseTransportPort.Execution() {
            @Override public io.saasforge.metadatarelease.core.model.ReleaseAccess access() { throw new AssertionError("Fixture authority only"); }
            @Override public io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord target() { return target; }
        };
    }

    private ReleaseBundle bundle() {
        ArtifactKey key = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "sales-report");
        String payload = json.canonicalJson(Map.of("code", "sales-report"));
        String digest = json.artifactDigest(key, "dev", "1", 1, payload,
                List.of(), List.of(), List.of(), java.util.List.of());
        PortableArtifact artifact = new PortableArtifact(
                new ArtifactRef(key, "dev", "1", digest), 1, payload,
                List.of(), List.of(), List.of(), java.util.List.of());
        List<ArtifactRef> roots = List.of(artifact.ref());
        String originKey = json.digestValue(roots);
        List<PortableArtifact> artifacts = List.of(artifact);
        String bundleDigest = json.digestValue(Map.of(
                "schemaVersion", 2,
                "originBundleKey", originKey,
                "roots", roots,
                "artifacts", artifacts));
        return new ReleaseBundle(2, originKey, roots, artifacts, bundleDigest);
    }

    private String receipt(String environment, String installationId, String state, String key) {
        return """
                {"success":true,"code":"SUCCESS","message":"success","data":{
                  "targetEnvironmentId":"%s","installationId":"%s","state":"%s","targetAppCode":"app-a",
                  "requestKey":"%s","bundleDigest":"%s"
                },"details":{},"traceId":"trace-1"}
                """.formatted(environment, installationId, state, key, bundle().bundleDigest());
    }

    private static String identity(String environment, String appCode) {
        return """
                {"success":true,"code":"SUCCESS","message":"success","data":{
                  "targetEnvironmentId":"%s","targetAppCode":"%s"
                },"details":{},"traceId":"trace-1"}
                """.formatted(environment, appCode);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        if (exchange.getRequestURI().getPath().endsWith("/identity")) {
            exchange.getResponseHeaders().set("X-Metadata-Release-Protocol", "2.1");
        }
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
