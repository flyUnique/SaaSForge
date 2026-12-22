package io.saasforge.notification.adapter.channel.sms.tencent;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedTencentCloudSmsHttpsTest {
    private static final Instant NOW = Instant.parse("2026-11-11T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String KEY = "synthetic-tencent-access-secret";
    private static final String ACCESS_ID = "synthetic-tencent-access-id";
    private static final String TOKEN = "synthetic-tencent-session-token";
    private static final String OK = """
            {"Response":{"SendStatusSet":[{"SerialNo":"sms-fixture-serial","PhoneNumber":"+85251234567",
                "Code":"Ok","Message":"accepted"}],"RequestId":"sms-fixture-request"}}
            """;

    @Test
    void selectedRouteUsesOfficialTc3AndPreservesTheSingleRecipientRequest() throws Exception {
        try (var endpoint = new Endpoint(200, OK)) {
            var credentials = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW.plusSeconds(25));
            var router = endpoint.router(credentials);
            assertThat(router.prepare(command(11L)).managed()).isTrue();
            var result = router.send(command(11L), execution(11L));
            assertThat(result.accepted()).isTrue();
            assertThat(result.providerMessageId()).isEqualTo("sms-fixture-serial");
            assertThat(result.providerStatus()).isEqualTo("Ok");
            assertThat(result.actualProviderCode()).isEqualTo("native-tencent");
            assertThat(credentials.admissions.get()).isEqualTo(1);
            assertThat(endpoint.calls.get()).isEqualTo(1);

            var wire = endpoint.request.get();
            assertThat(wire.action()).isEqualTo("SendSms");
            assertThat(wire.region()).isEqualTo("ap-hongkong");
            assertThat(wire.version()).isEqualTo("2021-01-11");
            assertThat(wire.token()).isEqualTo(TOKEN);
            var body = new JsonMapper().readTree(wire.body());
            assertThat(body.path("SmsSdkAppId").asString()).isEqualTo("1400123456");
            assertThat(body.path("PhoneNumberSet").get(0).asString()).isEqualTo("+85251234567");
            assertThat(body.path("TemplateId").asString()).isEqualTo("1234");
            assertThat(body.path("TemplateParamSet").get(0).asString()).isEqualTo("Zed");
            assertThat(body.path("TemplateParamSet").get(1).asString()).isEqualTo("Ada");
            assertThat(body.path("SignName").asString()).isEqualTo("Fixture Sign");
            assertThat(body.path("SenderId").asString()).isEqualTo("FixtureSender");
            assertThat(body.path("SessionContext").asString()).isEqualTo("fixture-trace");
            assertSignature(wire);
        }
    }

    @Test
    void wrongAppWrongVendorExpiredStsAndRevokedAdmissionDoNotReachTencent() throws Exception {
        try (var endpoint = new Endpoint(200, OK)) {
            var good = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW.plusSeconds(25));
            var wrong = new LeaseFixture(endpoint.origin, CloudVendor.ALIYUN, NOW.plusSeconds(25));
            var expired = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW);
            assertDenied(endpoint.router(good).send(command(11L), execution(12L)).failureDisposition());
            assertDenied(endpoint.router(wrong).send(command(11L), execution(11L)).failureDisposition());
            assertDenied(endpoint.router(expired).send(command(11L), execution(11L)).failureDisposition());
            good.revoked = true;
            assertDenied(endpoint.router(good).send(command(12L), execution(12L)).failureDisposition());
            assertThat(endpoint.calls.get()).isZero();
        }
    }

    @Test
    void knownRecipientRejectionPreservesTheProviderCodeWithoutResponseText() throws Exception {
        try (var endpoint = new Endpoint(200, """
                {"Response":{"SendStatusSet":[{"PhoneNumber":"+85251234567",
                    "Code":"FailedOperation.TemplateParamSetNotMatchApprovedTemplate",
                    "Message":"sensitive provider detail"}],"RequestId":"sms-fixture-request"}}
                """)) {
            var credentials = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW.plusSeconds(25));
            var result = endpoint.router(credentials).send(command(12L), execution(12L));
            assertThat(result.accepted()).isFalse();
            assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.RETRYABLE);
            assertThat(result.providerStatus()).isEqualTo("FailedOperation.TemplateParamSetNotMatchApprovedTemplate");
            assertThat(result.errorCode()).isEqualTo("SMS_SEND_FAILED");
            assertThat(result.errorMessage()).doesNotContain("sensitive provider detail");
            assertThat(endpoint.calls.get()).isEqualTo(1);
        }
    }

    @Test
    void redirectAndLostResponseAreUnknownAndNeverRepeatTheWireCall() throws Exception {
        for (int response : new int[]{307, 0}) {
            try (var endpoint = new Endpoint(response, "")) {
                var credentials = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW.plusSeconds(25));
                var result = endpoint.router(credentials).send(command(11L), execution(11L));
                assertThat(result.accepted()).isFalse();
                assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.UNKNOWN);
                assertThat(endpoint.calls.get()).isEqualTo(1);
                assertThat(endpoint.redirects.get()).isZero();
            }
        }
    }

    @Test
    void refusesAmbiguousOversizedAndCredentialEchoResponses() throws Exception {
        for (String response : List.of(
                OK.replace("Ok", "InternalError.SendAndRecvFail"),
                OK.replace("sms-fixture-serial", ACCESS_ID),
                OK.replace("accepted", "a".repeat(65_536)))) {
            try (var endpoint = new Endpoint(200, response)) {
                var credentials = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW.plusSeconds(25));
                var result = endpoint.router(credentials).send(command(11L), execution(11L));
                assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.UNKNOWN);
                assertThat(result.providerMessageId()).isNull();
                assertThat(result.providerStatus()).isEqualTo("UNKNOWN");
                assertThat(endpoint.calls.get()).isOne();
            }
        }
    }

    @Test
    void failureBeforeDispatchRemainsRetryable() throws Exception {
        try (var endpoint = new Endpoint(200, OK)) {
            var credentials = new LeaseFixture(endpoint.origin, CloudVendor.TENCENT, NOW.plusSeconds(25));
            var unavailable = new OkHttpClient.Builder().dns(host -> {
                throw new UnknownHostException(host);
            }).build();
            var result = endpoint.router(credentials, unavailable).send(command(11L), execution(11L));
            assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.RETRYABLE);
            assertThat(result.errorCode()).isEqualTo("SMS_SEND_FAILED");
            assertThat(credentials.admissions.get()).isZero();
            assertThat(endpoint.calls.get()).isZero();
        }
    }

    private static void assertDenied(SendFailureDisposition disposition) {
        assertThat(disposition).isEqualTo(SendFailureDisposition.PERMANENT);
    }

    private static SendMessageCommand command(Long appId) {
        var parameters = new LinkedHashMap<String, String>();
        parameters.put("z-first", "Zed");
        parameters.put("a-second", "Ada");
        return new SendMessageCommand(17L, appId, 25L, MessageChannel.SMS, MessageContentFormat.PLAIN_TEXT,
                "sms-router", null, RecipientType.PHONE_NUMBER, "+85251234567", null, null, true, null, null,
                "1234", "ignored-template-sign", parameters, "fixture-trace", SmsProviderSendMode.TEMPLATE_CODE,
                "TENCENT_CLOUD", Map.of());
    }

    private static NotificationProviderExecution execution(Long appId) {
        var scope = SecurityContext.systemExecution(new TenantContext(17L, "fixture", "STANDARD", "Fixture", 1),
                new AppContext(appId, "app-" + appId, "Fixture App", 1), "fixture-trace", "job:31");
        return new NotificationProviderExecution(scope, 3, new NotificationProviderExecution.JobAttempt(31L, 1),
                NOW.plusSeconds(30));
    }

    private static void assertSignature(WireRequest wire) throws Exception {
        var auth = wire.authorization();
        assertThat(auth).startsWith("TC3-HMAC-SHA256 Credential=" + ACCESS_ID + "/");
        String[] fields = auth.split(", ");
        String scope = fields[0].substring(fields[0].indexOf('/') + 1);
        assertThat(scope).endsWith("/sms/tc3_request");
        String signedHeaders = fields[1].substring("SignedHeaders=".length());
        StringBuilder headers = new StringBuilder();
        for (String header : signedHeaders.split(";")) {
            String value = switch (header) {
                case "content-type" -> wire.contentType();
                case "host" -> wire.host();
                case "x-tc-action" -> wire.action().toLowerCase(java.util.Locale.ROOT);
                default -> throw new AssertionError(header);
            };
            headers.append(header).append(':').append(value).append('\n');
        }
        String canonical = "POST\n/\n\n" + headers + "\n" + signedHeaders + "\n" + hash(wire.body());
        String signing = "TC3-HMAC-SHA256\n" + wire.timestamp() + "\n" + scope + "\n" + hash(canonical);
        String date = scope.substring(0, scope.indexOf('/'));
        byte[] signingKey = hmac(hmac(hmac(bytes("TC3" + KEY), date), "sms"), "tc3_request");
        assertThat(fields[2]).isEqualTo("Signature=" + HexFormat.of().formatHex(hmac(signingKey, signing)));
    }

    private static byte[] hmac(byte[] key, String value) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(bytes(value));
    }

    private static String hash(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes(value)));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static final class LeaseFixture implements TencentCloudSmsCredentialPort {
        private final Target target;
        private final CloudAccessKey material;
        private final AtomicInteger admissions = new AtomicInteger();
        private boolean revoked;

        private LeaseFixture(URI origin, CloudVendor vendor, Instant expiry) {
            target = new Target(origin, "ap-hongkong", "native-tencent", "1400123456", "Fixture Sign", "FixtureSender");
            material = new CloudAccessKey(vendor, ACCESS_ID, KEY, TOKEN, expiry);
        }

        @Override
        public Target target() {
            return target;
        }

        @Override
        public TencentCloudSmsResponse send(Target target, SendMessageCommand command,
                NotificationProviderExecution execution, TencentCloudSmsRequest request, AuthorizedSend operation) {
            assertThat(execution.context().appId()).isEqualTo(command.sourceAppId());
            return operation.send(material, NOW.plusSeconds(20), () -> {
                if (revoked) throw new Denied();
                admissions.incrementAndGet();
                return NOW.plusSeconds(20);
            });
        }
    }

    private record WireRequest(String action, String region, String version, String token, String authorization,
            String host, String contentType, String timestamp, String body) { }

    private static final class Endpoint implements AutoCloseable {
        private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("sms.fixture.test"));
        private final AtomicReference<WireRequest> request = new AtomicReference<>();
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicInteger redirects = new AtomicInteger();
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
            transport = new OkHttpClient.Builder().dns(host -> {
                if (!"sms.fixture.test".equals(host)) throw new UnknownHostException(host);
                return List.of(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
            }).sslSocketFactory(identity.sslContext().getSocketFactory(),
                    (X509TrustManager) trust.getTrustManagers()[0]).build();
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            origin = URI.create("https://sms.fixture.test:" + server.getAddress().getPort());
            server.createContext("/redirected", exchange -> {
                redirects.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                request.set(new WireRequest(headers.getFirst("X-TC-Action"), headers.getFirst("X-TC-Region"),
                        headers.getFirst("X-TC-Version"), headers.getFirst("X-TC-Token"), headers.getFirst("Authorization"),
                        headers.getFirst("Host"), headers.getFirst("Content-Type"), headers.getFirst("X-TC-Timestamp"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                if (status == 307) {
                    exchange.getResponseHeaders().set("Location", origin + "/redirected");
                    exchange.sendResponseHeaders(status, -1);
                } else if (status != 0) {
                    byte[] body = bytes(response);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
        }

        private RoutingSmsMessageChannelPort router(LeaseFixture credentials) {
            return router(credentials, transport);
        }

        private RoutingSmsMessageChannelPort router(LeaseFixture credentials, OkHttpClient client) {
            var sender = new TencentCloudSmsSender(new TencentCloudSmsMessageChannelPort(
                    new TencentCloudSmsProperties(), new SdkTencentCloudSmsGateway(credentials, CLOCK, Duration.ofSeconds(5), client)));
            return new RoutingSmsMessageChannelPort("sms-router", List.of(), List.of(sender));
        }

        @Override
        public void close() {
            server.stop(0);
            transport.connectionPool().evictAll();
            transport.dispatcher().executorService().shutdown();
            identity.close();
        }
    }
}
