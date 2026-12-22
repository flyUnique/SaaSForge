package io.saasforge.ocr.adapter.provider.aliyun;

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
import java.net.URLDecoder;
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

class AliyunManagedOcrHttpsTest {
    private static final Instant NOW = Instant.parse("2026-11-11T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final URI IMAGE = URI.create("https://files.example.test/source.png?proof=synthetic-source");
    private static final ProviderHttpCredentials.Attempt OWNER = new ProviderHttpCredentials.Attempt() {
        @Override public Long sourceAppId() { return 11L; }
        @Override public Long tenantId() { return 17L; }
        @Override public Instant deadline() { return NOW.plusSeconds(20); }
    };

    @Test
    void officialSdkPreservesRecognitionOptionsStsAndNativeResponse() throws Exception {
        try (var endpoint = new Endpoint(200, """
                {"RequestId":"controlled-aliyun-request","Data":{"Content":"controlled text","Width":100,"Height":80}}
                """)) {
            var fixture = new LeaseFixture(CloudVendor.ALIYUN, NOW.plusSeconds(30));
            var result = endpoint.provider(fixture).recognize(request(OWNER));

            assertThat(result.providerRequestId()).isEqualTo("controlled-aliyun-request");
            assertThat(result.textBlocks()).singleElement().satisfies(block -> assertThat(block.text()).isEqualTo("controlled text"));
            assertThat(result.nativeEvidence().resolve("/Data/Content").asText()).isEqualTo("controlled text");
            assertThat(endpoint.request.get()).satisfies(sent -> {
                assertThat(sent.method()).isEqualTo("POST");
                assertThat(sent.action()).isEqualTo("RecognizeAllText");
                assertThat(sent.version()).isEqualTo("2021-07-07");
                assertThat(sent.token()).isEqualTo("synthetic-session-token");
                assertThat(sent.authorization()).startsWith("ACS3-HMAC-SHA256 Credential=synthetic-access-id,");
                assertThat(sent.parameters()).contains("Url=" + IMAGE, "Type=General", "OutputCoordinate=points", "OutputOricoord=true");
            });
            assertThat(fixture.dispatches.get()).isEqualTo(1);
            assertThat(fixture.returns.get()).isEqualTo(1);
        }
    }

    @Test
    void prewireVendorExpiryAndOwnerFailuresNeverDispatch() throws Exception {
        try (var endpoint = new Endpoint(200, "{}")) {
            var wrongVendor = new LeaseFixture(CloudVendor.TENCENT, NOW.plusSeconds(30));
            var expired = new LeaseFixture(CloudVendor.ALIYUN, NOW);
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
    void doesNotFollowRedirectOrRetryKnownCloudFailure() throws Exception {
        for (int status : new int[] {307, 503}) {
            try (var endpoint = new Endpoint(status, "{\"Code\":\"ServiceUnavailable\",\"Message\":\"private body\"}")) {
                var fixture = new LeaseFixture(CloudVendor.ALIYUN, NOW.plusSeconds(30));
                assertThatThrownBy(() -> endpoint.provider(fixture).recognize(request(OWNER)))
                        .isInstanceOfSatisfying(ProviderException.class, error -> {
                            assertThat(error.getMessage()).doesNotContain("private body");
                            if (status == 503) {
                                assertThat(error.errorCode()).isEqualTo("ALIYUN_OCR_UNAVAILABLE");
                                assertThat(error.outcomeKnown()).isTrue();
                                assertThat(error.retryable()).isTrue();
                            }
                        });
                assertThat(endpoint.request.get()).isNotNull();
                assertThat(endpoint.redirects.get()).isZero();
                assertThat(endpoint.calls.get()).isEqualTo(1);
                assertThat(fixture.dispatches.get()).isEqualTo(1);
            }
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

    private static final class LeaseFixture implements OcrNativeCredentials {
        private final CloudAccessKey key;
        private final AtomicInteger acquisitions = new AtomicInteger();
        private final AtomicInteger dispatches = new AtomicInteger();
        private final AtomicInteger returns = new AtomicInteger();

        private LeaseFixture(CloudVendor vendor, Instant expiry) {
            key = new CloudAccessKey(vendor, "synthetic-access-id", "synthetic-access-secret", "synthetic-session-token", expiry);
        }

        @Override public <T> T use(Request request, Function<Lease, T> action) {
            acquisitions.incrementAndGet();
            assertThat(request.owner()).isSameAs(OWNER);
            assertThat(request.recognitionType()).isEqualTo(OcrRecognitionType.GENERAL_TEXT);
            assertThat(request.target().vendor()).isEqualTo(CloudVendor.ALIYUN);
            return action.apply(new Lease() {
                @Override public CloudAccessKey material() { return key; }
                @Override public Instant deadline() { return NOW.plusSeconds(15); }
                @Override public void dispatch(URI actualEndpoint) {
                    assertThat(actualEndpoint.getRawAuthority()).isEqualTo(request.target().origin().getRawAuthority());
                    dispatches.incrementAndGet();
                }
                @Override public void returned(OcrNativeCredentials.Outcome outcome) { returns.incrementAndGet(); }
            });
        }
    }

    private record WireRequest(String method, String action, String version, String token, String authorization, String parameters) { }

    private static final class Endpoint implements AutoCloseable {
        private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("localhost"));
        private final AtomicReference<WireRequest> request = new AtomicReference<>();
        private final AtomicInteger redirects = new AtomicInteger();
        private final AtomicInteger calls = new AtomicInteger();
        private final HttpsServer server;
        private final URI origin;
        private final OkHttpClient transport;

        private Endpoint(int status, String response) throws Exception {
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
                calls.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                String parameters = exchange.getRequestURI().getRawQuery() + "&"
                        + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                request.set(new WireRequest(exchange.getRequestMethod(), headers.getFirst("x-acs-action"), headers.getFirst("x-acs-version"),
                        headers.getFirst("x-acs-security-token"), headers.getFirst("Authorization"), URLDecoder.decode(parameters, StandardCharsets.UTF_8)));
                var bytes = response.getBytes(StandardCharsets.UTF_8);
                if (status == 307) exchange.getResponseHeaders().set("Location", origin + "/redirected");
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
        }

        private AliyunOcrProvider provider(LeaseFixture fixture) {
            return new AliyunOcrProvider(new Target(CloudVendor.ALIYUN, origin, "cn-hangzhou"),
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
