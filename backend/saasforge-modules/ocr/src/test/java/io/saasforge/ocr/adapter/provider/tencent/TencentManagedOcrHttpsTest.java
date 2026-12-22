package io.saasforge.ocr.adapter.provider.tencent;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TencentManagedOcrHttpsTest {
    private static final Instant NOW = Instant.parse("2026-11-11T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final URI IMAGE = URI.create("https://files.example.test/source.png?proof=synthetic-source");
    private static final ProviderHttpCredentials.Attempt OWNER = new ProviderHttpCredentials.Attempt() {
        @Override public Long sourceAppId() { return 11L; }
        @Override public Long tenantId() { return 17L; }
        @Override public Instant deadline() { return NOW.plusSeconds(20); }
    };

    @Test
    void officialSdkUsesStsAndMapsTheRealTlsResponse() throws Exception {
        try (var endpoint = new Endpoint(false)) {
            var fixture = new LeaseFixture(key(CloudVendor.TENCENT, NOW.plusSeconds(30)));
            var result = endpoint.provider(fixture).recognize(request(OWNER));

            assertThat(result.providerRequestId()).isEqualTo("controlled-tencent-request");
            assertThat(result.textBlocks()).singleElement().satisfies(block -> assertThat(block.text()).isEqualTo("controlled text"));
            assertThat(endpoint.request.get()).satisfies(sent -> {
                assertThat(sent.method()).isEqualTo("POST");
                assertThat(sent.action()).isEqualTo("GeneralAccurateOCR");
                assertThat(sent.version()).isEqualTo("2018-11-19");
                assertThat(sent.region()).isEqualTo("ap-hongkong");
                assertThat(sent.token()).isEqualTo("synthetic-session-token");
                assertThat(sent.authorization()).startsWith("TC3-HMAC-SHA256 Credential=synthetic-access-id/");
                assertThat(sent.body()).contains("\"ImageUrl\":\"" + IMAGE + "\"");
            });
            assertThat(fixture.dispatches.get()).isEqualTo(1);
            assertThat(fixture.returns.get()).isEqualTo(1);
        }
    }

    @Test
    void wrongVendorExpiredMaterialAndMissingOwnerCannotReachTheWire() throws Exception {
        try (var endpoint = new Endpoint(false)) {
            var wrongVendor = new LeaseFixture(key(CloudVendor.ALIYUN, NOW.plusSeconds(30)));
            var expired = new LeaseFixture(key(CloudVendor.TENCENT, NOW));
            assertDenied(() -> endpoint.provider(wrongVendor).recognize(request(OWNER)));
            assertDenied(() -> endpoint.provider(expired).recognize(request(OWNER)));
            assertDenied(() -> endpoint.provider(expired).recognize(request(null)));
            assertThat(expired.acquisitions.get()).isEqualTo(1);
            assertThat(wrongVendor.dispatches.get()).isZero();
            assertThat(expired.dispatches.get()).isZero();
            assertThat(endpoint.request.get()).isNull();
        }
    }

    @Test
    void vaultRejectionAtTheFinalWireCheckCannotSendTheSignedRequest() throws Exception {
        try (var endpoint = new Endpoint(false)) {
            var fixture = new LeaseFixture(key(CloudVendor.TENCENT, NOW.plusSeconds(30)), true);
            assertDenied(() -> endpoint.provider(fixture).recognize(request(OWNER)));
            assertThat(fixture.dispatches.get()).isEqualTo(1);
            assertThat(fixture.returns.get()).isZero();
            assertThat(endpoint.request.get()).isNull();
        }
    }

    @Test
    void tightenedLeaseDeadlineIsRecheckedBeforeTheFirstRequestByte() throws Exception {
        try (var endpoint = new Endpoint(false)) {
            var fixture = new LeaseFixture(key(CloudVendor.TENCENT, NOW.plusSeconds(30)), false, true);
            assertDenied(() -> endpoint.provider(fixture).recognize(request(OWNER)));
            assertThat(fixture.dispatches.get()).isEqualTo(1);
            assertThat(endpoint.request.get()).isNull();
        }
    }

    @Test
    void supplierResponseEchoNeverBecomesAnOcrResult() throws Exception {
        try (var endpoint = new Endpoint(false, "fixture echoed synthetic-session-token")) {
            var fixture = new LeaseFixture(key(CloudVendor.TENCENT, NOW.plusSeconds(30)));
            assertThatThrownBy(() -> endpoint.provider(fixture).recognize(request(OWNER)))
                    .isInstanceOfSatisfying(ProviderException.class, failure -> {
                        assertThat(failure.errorCode()).isEqualTo("OCR_NATIVE_CREDENTIAL_ECHO");
                        assertThat(failure.getMessage()).doesNotContain("synthetic-session-token");
                        assertThat(failure.outcomeKnown()).isTrue();
                    });
            assertThat(endpoint.request.get()).isNotNull();
            assertThat(fixture.returns.get()).isEqualTo(1);
        }
    }

    @Test
    void redirectIsNeverFollowedByTheSdk() throws Exception {
        try (var endpoint = new Endpoint(true)) {
            var fixture = new LeaseFixture(key(CloudVendor.TENCENT, NOW.plusSeconds(30)));
            assertThatThrownBy(() -> endpoint.provider(fixture).recognize(request(OWNER))).isInstanceOf(ProviderException.class);
            assertThat(endpoint.request.get()).isNotNull();
            assertThat(endpoint.redirects.get()).isZero();
            assertThat(fixture.dispatches.get()).isEqualTo(1);
        }
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ProviderException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo("OCR_NATIVE_CREDENTIAL_DENIED");
            assertThat(failure.retryable()).isFalse();
            assertThat(failure.outcomeKnown()).isTrue();
        });
    }

    private static OcrProviderRequest request(ProviderHttpCredentials.Attempt attempt) {
        return new OcrProviderRequest(OcrRecognitionType.GENERAL_TEXT, IMAGE, "source.png", "image/png", null, null, null, attempt);
    }

    private static CloudAccessKey key(CloudVendor vendor, Instant expiry) {
        return new CloudAccessKey(vendor, "synthetic-access-id", "synthetic-access-secret", "synthetic-session-token", expiry);
    }

    private static final class LeaseFixture implements OcrNativeCredentials {
        private final CloudAccessKey key;
        private final boolean denyDispatch;
        private final boolean tightenDeadline;
        private final AtomicInteger acquisitions = new AtomicInteger();
        private final AtomicInteger dispatches = new AtomicInteger();
        private final AtomicInteger returns = new AtomicInteger();

        private LeaseFixture(CloudAccessKey key) { this(key, false); }

        private LeaseFixture(CloudAccessKey key, boolean denyDispatch) { this(key, denyDispatch, false); }

        private LeaseFixture(CloudAccessKey key, boolean denyDispatch, boolean tightenDeadline) {
            this.key = key;
            this.denyDispatch = denyDispatch;
            this.tightenDeadline = tightenDeadline;
        }

        @Override public <T> T use(Request request, Function<Lease, T> action) {
            acquisitions.incrementAndGet();
            assertThat(request.owner()).isSameAs(OWNER);
            assertThat(request.recognitionType()).isEqualTo(OcrRecognitionType.GENERAL_TEXT);
            assertThat(request.target().vendor()).isEqualTo(CloudVendor.TENCENT);
            return action.apply(new Lease() {
                private Instant cutoff = NOW.plusSeconds(15);
                @Override public CloudAccessKey material() { return key; }
                @Override public Instant deadline() { return cutoff; }
                @Override public void dispatch(URI actualEndpoint) {
                    assertThat(actualEndpoint.getRawAuthority()).isEqualTo(request.target().origin().getRawAuthority());
                    dispatches.incrementAndGet();
                    if (denyDispatch) throw new OcrNativeCredentials.Denied();
                    if (tightenDeadline) cutoff = NOW;
                }
                @Override public void returned(OcrNativeCredentials.Outcome outcome) { returns.incrementAndGet(); }
            });
        }
    }

    private record WireRequest(String method, String action, String version, String region, String token,
            String authorization, String body) { }

    private static final class Endpoint implements AutoCloseable {
        private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("localhost"));
        private final AtomicReference<WireRequest> request = new AtomicReference<>();
        private final AtomicInteger redirects = new AtomicInteger();
        private final HttpsServer server;
        private final URI origin;
        private final OkHttpClient transport;

        private Endpoint(boolean redirect) throws Exception { this(redirect, "controlled text"); }

        private Endpoint(boolean redirect, String responseText) throws Exception {
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(identity.keyStorePath())) {
                keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
            }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(keys);
            transport = new OkHttpClient.Builder().sslSocketFactory(identity.sslContext().getSocketFactory(),
                    (X509TrustManager) trust.getTrustManagers()[0]).build();
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            origin = URI.create("https://127.0.0.1:" + server.getAddress().getPort());
            server.createContext("/redirected", exchange -> {
                redirects.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.createContext("/", exchange -> {
                var headers = exchange.getRequestHeaders();
                request.set(new WireRequest(exchange.getRequestMethod(), headers.getFirst("X-TC-Action"), headers.getFirst("X-TC-Version"),
                        headers.getFirst("X-TC-Region"), headers.getFirst("X-TC-Token"), headers.getFirst("Authorization"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                if (redirect) {
                    exchange.getResponseHeaders().set("Location", origin + "/redirected");
                    exchange.sendResponseHeaders(307, -1);
                } else {
                    var body = ("{\"Response\":{\"RequestId\":\"controlled-tencent-request\",\"TextDetections\":[{\"DetectedText\":\"" + responseText + "\"}]}}")
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
        }

        private TencentOcrProvider provider(LeaseFixture fixture) {
            return new TencentOcrProvider(new Target(CloudVendor.TENCENT, origin, "ap-hongkong"),
                    Duration.ofSeconds(10), CLOCK, fixture, transport);
        }

        @Override public void close() {
            server.stop(0);
            transport.connectionPool().evictAll();
            transport.dispatcher().executorService().shutdown();
            identity.close();
        }
    }
}
