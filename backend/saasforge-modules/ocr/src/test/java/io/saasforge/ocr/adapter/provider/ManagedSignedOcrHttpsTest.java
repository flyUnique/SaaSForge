package io.saasforge.ocr.adapter.provider;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider;
import io.saasforge.ocr.adapter.provider.volcengine.VolcengineOcrProvider;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedSignedOcrHttpsTest {
    private static final Instant NOW = Instant.parse("2026-11-11T04:15:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final OcrNativeCredentials.BindingIdentity BINDING = new OcrNativeCredentials.BindingIdentity(5L, 7L, 11L, 13L);
    private static final String PROJECT = "synthetic-project";
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final URI IMAGE = URI.create("https://controlled-files.example.test/page.png?proof=synthetic-file");
    private static final ProviderHttpCredentials.Attempt OWNER = new ProviderHttpCredentials.Attempt() {
        @Override public Long sourceAppId() { return 37L; }
        @Override public Long tenantId() { return 41L; }
        @Override public Instant deadline() { return NOW.plusSeconds(20); }
    };

    @ParameterizedTest
    @EnumSource(value = CloudVendor.class, names = {"VOLCENGINE", "HUAWEI"})
    void managedMaterialSignsOneActualTlsRequestAtTheExactProviderOperation(CloudVendor vendor) throws Exception {
        try (var fixture = new Fixture(vendor)) {
            var material = new LeaseFixture(vendor, NOW.plusSeconds(20));
            var provider = fixture.provider(material);
            var result = provider.recognize(request(OWNER));
            assertThat(provider.requiresManagedCredentialProof()).isTrue();
            assertThat(result.textBlocks()).singleElement().satisfies(block -> assertThat(block.text()).isEqualTo("controlled text"));
            assertThat(material.dispatched.get()).isEqualTo(1);
            assertThat(material.returned.get()).isEqualTo(1);
            assertThat(fixture.received).singleElement().satisfies(wire -> {
                assertThat(wire.method()).isEqualTo("POST");
                assertThat(independentSignature(vendor, wire)).isEqualTo(signatureField(wire.authorization(), "Signature"));
                assertThat(wire.token()).isEqualTo("synthetic-native-token");
                if (vendor == CloudVendor.HUAWEI) {
                    assertThat(wire.path()).isEqualTo("/v2/" + PROJECT + "/ocr/general-text");
                    assertThat(wire.authorization()).startsWith("SDK-HMAC-SHA256 Access=synthetic-native-id, SignedHeaders=")
                            .contains("x-project-id", "x-security-token");
                    assertThat(wire.project()).isEqualTo(PROJECT);
                    assertThat(new JsonMapper().readTree(wire.body()).path("url").asText()).isEqualTo(IMAGE.toASCIIString());
                } else {
                    assertThat(wire.path()).isEqualTo("/?Action=OCRNormal&Version=2020-08-26");
                    assertThat(wire.authorization()).startsWith("HMAC-SHA256 Credential=synthetic-native-id/")
                            .contains("/cn-north-1/cv/request", "x-security-token");
                    assertThat(wire.body()).contains("image_url=", "%3Fproof%3Dsynthetic-file");
                }
            });
            if (vendor == CloudVendor.HUAWEI) {
                assertThat(provider.nativeBinding()).isPresent();
                assertThat(fixture.provider(new LeaseFixture(vendor, NOW.plusSeconds(40))).nativeBinding())
                        .isEqualTo(provider.nativeBinding());
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = CloudVendor.class, names = {"VOLCENGINE", "HUAWEI"})
    void expiredOrDeniedMaterialCannotReachWireAndLostReplyCannotRetryInsideTheTransport(CloudVendor vendor) throws Exception {
        try (var fixture = new Fixture(vendor)) {
            var expired = new LeaseFixture(vendor, NOW);
            assertDenied(() -> fixture.provider(expired).recognize(request(OWNER)));
            assertDenied(() -> fixture.provider(expired).recognize(request(null)));
            var wrong = new LeaseFixture(CloudVendor.TENCENT, NOW.plusSeconds(20));
            assertDenied(() -> fixture.provider(wrong).recognize(request(OWNER)));
            var denied = new LeaseFixture(vendor, NOW.plusSeconds(20));
            denied.deny = true;
            assertDenied(() -> fixture.provider(denied).recognize(request(OWNER)));
            if (vendor == CloudVendor.HUAWEI) {
                var changed = new LeaseFixture(vendor, NOW.plusSeconds(20));
                changed.bindingIdentity = new OcrNativeCredentials.BindingIdentity(5L, 8L, 11L, 14L);
                assertDenied(() -> fixture.provider(changed).recognize(request(OWNER)));
            }
            assertThat(fixture.received).isEmpty();

            var redirected = new LeaseFixture(vendor, NOW.plusSeconds(20));
            fixture.redirect = true;
            assertThatThrownBy(() -> fixture.provider(redirected).recognize(request(OWNER))).isInstanceOf(ProviderException.class);
            assertThat(fixture.received).hasSize(1);
            fixture.redirect = false;
            fixture.lose = true;
            var lost = new LeaseFixture(vendor, NOW.plusSeconds(20));
            assertThatThrownBy(() -> fixture.provider(lost).recognize(request(OWNER)))
                    .isInstanceOfSatisfying(ProviderException.class, failure -> assertThat(failure.outcomeKnown()).isFalse());
            assertThat(fixture.received).hasSize(2);
            assertThat(lost.dispatched.get()).isEqualTo(1);
            assertThat(lost.returned.get()).isZero();
        }
    }

    private static OcrProvider.OcrProviderRequest request(ProviderHttpCredentials.Attempt owner) {
        return new OcrProvider.OcrProviderRequest(OcrRecognitionType.GENERAL_TEXT, IMAGE, "page.png", "image/png",
                200, 100, null, owner);
    }

    private static void assertDenied(Runnable request) {
        assertThatThrownBy(request::run).isInstanceOfSatisfying(ProviderException.class,
                error -> assertThat(error.errorCode()).isEqualTo("OCR_NATIVE_CREDENTIAL_DENIED"));
    }

    private record Wire(String method, String path, String authorization, String token, String project, String body,
            Map<String, String> headers) { }

    private static String independentSignature(CloudVendor vendor, Wire wire) throws Exception {
        String signed = signatureField(wire.authorization(), "SignedHeaders");
        StringBuilder canonicalHeaders = new StringBuilder();
        for (String name : signed.split(";")) {
            canonicalHeaders.append(name).append(':').append(wire.headers().get(name).trim()).append('\n');
        }
        URI target = URI.create(wire.path());
        boolean huawei = vendor == CloudVendor.HUAWEI;
        String path = huawei ? target.getRawPath() + "/" : target.getRawPath();
        String query = huawei ? "" : target.getRawQuery();
        String canonical = wire.method() + "\n" + path + "\n" + query + "\n"
                + canonicalHeaders + "\n" + signed + "\n" + sha(wire.body());
        byte[] key = "synthetic-native-secret".getBytes(UTF_8);
        String toSign;
        if (huawei) {
            toSign = "SDK-HMAC-SHA256\n" + wire.headers().get("x-sdk-date") + "\n" + sha(canonical);
        } else {
            String timestamp = wire.headers().get("x-date");
            String day = timestamp.substring(0, 8);
            String scope = day + "/cn-north-1/cv/request";
            for (String part : scope.split("/")) key = hmac(key, part);
            toSign = "HMAC-SHA256\n" + timestamp + "\n" + scope + "\n" + sha(canonical);
        }
        return HexFormat.of().formatHex(hmac(key, toSign));
    }

    private static String signatureField(String authorization, String name) {
        return authorization.substring(authorization.indexOf(name + "=") + name.length() + 1).split(",", 2)[0];
    }

    private static String sha(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
    }

    private static byte[] hmac(byte[] key, String value) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(value.getBytes(UTF_8));
    }

    private static final class LeaseFixture implements OcrNativeCredentials {
        private final CloudAccessKey key;
        private final AtomicInteger dispatched = new AtomicInteger();
        private final AtomicInteger returned = new AtomicInteger();
        private boolean deny;
        private OcrNativeCredentials.BindingIdentity bindingIdentity = BINDING;

        private LeaseFixture(CloudVendor vendor, Instant expiry) {
            key = new CloudAccessKey(vendor, "synthetic-native-id", "synthetic-native-secret",
                    "synthetic-native-token", expiry);
        }

        @Override public <T> T use(Request request, Function<OcrNativeCredentials.Lease, T> action) {
            assertThat(request.owner()).isSameAs(OWNER);
            if (request.target().vendor() == CloudVendor.HUAWEI) assertThat(request.bindingIdentity()).isEqualTo(BINDING);
            return action.apply(new OcrNativeCredentials.Lease() {
                @Override public CloudAccessKey material() { return key; }
                @Override public Instant deadline() { return OWNER.deadline(); }
                @Override public OcrNativeCredentials.BindingIdentity bindingIdentity() { return LeaseFixture.this.bindingIdentity; }
                @Override public void dispatch(URI endpoint) {
                    dispatched.incrementAndGet();
                    if (deny) throw new Denied();
                    if (request.target().vendor() == CloudVendor.HUAWEI) {
                        assertThat(endpoint.getRawPath()).isEqualTo("/v2/" + request.target().projectId() + "/ocr/general-text");
                    } else {
                        assertThat(endpoint.getRawQuery()).isEqualTo("Action=OCRNormal&Version=2020-08-26");
                    }
                }
                @Override public void returned(OcrNativeCredentials.Outcome outcome) {
                    if (outcome.safeFailureCode() == null) returned.incrementAndGet();
                }
            });
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final CloudVendor vendor;
        private final ControlledHttpsIdentity tls;
        private final HttpsServer server;
        private final OkHttpClient client;
        private final List<Wire> received = new CopyOnWriteArrayList<>();
        private volatile boolean redirect;
        private volatile boolean lose;

        private Fixture(CloudVendor vendor) throws Exception {
            this.vendor = vendor;
            tls = ControlledHttpsIdentity.create(List.of("localhost"));
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
            server.createContext("/", exchange -> {
                try (exchange) {
                    var headers = exchange.getRequestHeaders();
                    var canonicalHeaders = new TreeMap<String, String>();
                    headers.forEach((name, values) -> canonicalHeaders.put(name.toLowerCase(Locale.ROOT), values.getFirst()));
                    received.add(new Wire(exchange.getRequestMethod(), exchange.getRequestURI().toASCIIString(),
                            headers.getFirst("Authorization"), headers.getFirst("X-Security-Token"),
                            headers.getFirst("X-Project-Id"), new String(exchange.getRequestBody().readAllBytes(), UTF_8),
                            Map.copyOf(canonicalHeaders)));
                    if (lose) return;
                    if (redirect) {
                        exchange.getResponseHeaders().set("Location", "/unexpected");
                        exchange.sendResponseHeaders(307, -1);
                        return;
                    }
                    byte[] reply = (vendor == CloudVendor.HUAWEI
                            ? "{\"result\":{\"words_block_count\":1,\"words_block_list\":[{\"words\":\"controlled text\"}]}}"
                            : "{\"code\":10000,\"data\":{\"line_texts\":[\"controlled text\"]}}").getBytes(UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("X-Request-Id", "controlled-wire");
                    exchange.sendResponseHeaders(200, reply.length);
                    exchange.getResponseBody().write(reply);
                }
            });
            server.start();
            var store = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(tls.keyStorePath())) {
                store.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
            }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            client = new OkHttpClient.Builder()
                    .sslSocketFactory(tls.sslContext().getSocketFactory(), (X509TrustManager) trust.getTrustManagers()[0]).build();
        }

        private OcrProvider provider(OcrNativeCredentials credentials) {
            URI origin = URI.create("https://127.0.0.1:" + server.getAddress().getPort());
            var mapper = new JsonMapper();
            if (vendor == CloudVendor.HUAWEI) {
                var target = new OcrNativeCredentials.Target(vendor, origin, "cn-north-4", PROJECT);
                return new HuaweiOcrProvider(client, mapper, target, HuaweiOcrProvider.TextOperation.GENERAL_TEXT,
                        false, false, TIMEOUT, CLOCK, credentials, BINDING);
            }
            return new VolcengineOcrProvider(client, mapper, new OcrNativeCredentials.Target(vendor, origin, "cn-north-1"),
                    TIMEOUT, CLOCK, credentials);
        }

        @Override public void close() {
            server.stop(0);
            client.connectionPool().evictAll();
            tls.close();
        }
    }
}
