package io.saasforge.iam.adapter.directory.dingtalk;

import io.saasforge.iam.port.directory.DirectoryIntegrationException;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkDirectoryGatewayTest {
    private static final DirectorySourceKey SOURCE = new DirectorySourceKey("employees", "test-company");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-14T00:00:00Z"), ZoneOffset.UTC);
    private final AtomicReference<String> body = new AtomicReference<>(response("-101"));
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final AtomicReference<String> timestamp = new AtomicReference<>();
    private final AtomicReference<String> sign = new AtomicReference<>();
    private HttpServer server;
    private KeyPair keys;

    @BeforeEach
    void startProxy() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/proxy/dingTalk/api/v1/open/getDingUser", exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            query.set(exchange.getRequestURI().getRawQuery());
            timestamp.set(exchange.getRequestHeaders().getFirst("timestamp"));
            sign.set(exchange.getRequestHeaders().getFirst("sign"));
            byte[] content = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, content.length);
            try (var output = exchange.getResponseBody()) {
                output.write(content);
            }
        });
        server.start();
    }

    @AfterEach
    void stopProxy() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void signsOpenRequestAndPreservesNegativeDirectoryUuid() throws Exception {
        for (String suffix : new String[]{"test-company", "test%2Dcompany"}) {
            var gateway = gateway(suffix, 32_768);
            assertThatCode(() -> gateway.fetchPage(SOURCE, 1, 1)).doesNotThrowAnyException();
            var page = gateway.fetchPage(SOURCE, 1, 1);
            assertThat(page.pageNo()).isEqualTo(1);
            assertThat(page.pageSize()).isEqualTo(1);
            assertThat(page.total()).isEqualTo(1L);
            assertThat(page.users().getFirst().uuid()).isEqualTo("-101");
            assertThat(page.users().getFirst().dingUserId()).isEqualTo("ding-user-a");
            assertThat(page.users().getFirst().unionId()).isEqualTo("union-a");
            assertThat(page.users().getFirst().mobile()).isNull();
            assertThat(page.users().getFirst().email()).isNull();
            // active describes activation, not departure; only isFired has departure semantics.
            assertThat(page.users().getFirst().departed()).isFalse();
            assertThat(method.get()).isEqualTo("POST");
            assertThat(path.get()).isEqualTo("/proxy/dingTalk/api/v1/open/getDingUser");
            assertThat(query.get()).contains("companyObject=" + suffix).contains("pageNo=1").contains("pageSize=1");
            assertThat(timestamp.get()).isEqualTo("1791936000000");
            var cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.DECRYPT_MODE, keys.getPublic());
            assertThat(new String(cipher.doFinal(Base64.getDecoder().decode(sign.get())), StandardCharsets.UTF_8))
                    .isEqualTo("1791936000000");
        }
    }

    @Test
    void timesOutTheCompleteExchangeAndDoesNotFollowRedirects() {
        server.createContext("/slow/dingTalk/api/v1/open/getDingUser", exchange -> {
            try {
                Thread.sleep(500);
                exchange.sendResponseHeaders(200, 0);
                exchange.close();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        var connection = new DingtalkDirectoryConnection(SOURCE,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow/dingTalk/api/v1/open/getDingUser"),
                Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()),
                Duration.ofMillis(100), 32_768);
        var gateway = new DingtalkDirectoryGateway(connection, HttpClient.newHttpClient(), CLOCK);
        assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 1, 1))
                .isInstanceOf(DirectoryIntegrationException.class)
                .satisfies(error -> assertThat(((DirectoryIntegrationException) error).errorCode())
                        .isIn("DIRECTORY_REQUEST_TIMEOUT", "DIRECTORY_TRANSPORT_FAILED"));
        assertThatThrownBy(() -> new DingtalkDirectoryGateway(connection,
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS).build(), CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesLargeExternalIntegerAndRejectsCrossSourceSelection() {
        body.set(response("92233720368547758081234567"));
        var gateway = gateway("", 32_768);
        assertThat(gateway.fetchPage(SOURCE, 1, 1).users().getFirst().uuid())
                .isEqualTo("92233720368547758081234567");
        assertThatThrownBy(() -> gateway.fetchPage(new DirectorySourceKey("employees", "other-company"), 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBusinessFailureMalformedPageDuplicateIdentityAndOversizedResponse() {
        var gateway = gateway("", 32_768);
        for (String invalid : new String[]{
                "{\"code\":40001,\"data\":null}",
                "{\"code\":100,\"data\":null}",
                response("-101").replace("\"pageNum\":1", "\"pageNum\":2"),
                response("-101").replace("\"uuid\":-101", "\"uuid\":1.5"),
                response("-101").replace("\"isFired\":0", "\"isFired\":null")
        }) {
            body.set(invalid);
            assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 1, 1))
                    .isInstanceOf(DirectoryIntegrationException.class);
        }
        body.set("""
                {"code":100,"data":{"pageNum":1,"pageSize":2,"total":2,
                  "list":[{"uuid":-101,"userId":"a","name":"A","isFired":0},
                          {"uuid":-101,"userId":"b","name":"B","isFired":0}]}}
                """);
        assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 1, 2)).isInstanceOf(DirectoryIntegrationException.class);
        body.set("x".repeat(4096));
        assertThatThrownBy(() -> gateway("", 1024).fetchPage(SOURCE, 1, 1))
                .isInstanceOf(DirectoryIntegrationException.class);
    }

    @Test
    void acceptsTheCompleteOpenUrlWithoutInventingCompanyParametersAndRejectsPaginationOverrides() {
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/proxy/dingTalk/api/v1/open/getDingUser";
        String key = Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());
        var gateway = new DingtalkDirectoryGateway(new DingtalkDirectoryConnection(SOURCE, URI.create(endpoint),
                key, Duration.ofSeconds(2), 32_768), HttpClient.newHttpClient(), CLOCK);
        assertThat(gateway.fetchPage(SOURCE, 1, 1).users()).hasSize(1);
        assertThat(query.get()).isEqualTo("pageNo=1&pageSize=1");
        for (String suffix : new String[]{"?pageNo=3", "?%70ageSize=1", "?companyObject=a&companyObject=b", "#fragment"}) {
            assertThatThrownBy(() -> new DingtalkDirectoryConnection(SOURCE, URI.create(endpoint + suffix), key,
                    Duration.ofSeconds(2), 32_768)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private DingtalkDirectoryGateway gateway(String suffix, int maxBytes) {
        String company = suffix.isEmpty() ? "test-company" : suffix;
        var connection = new DingtalkDirectoryConnection(SOURCE,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                        + "/proxy/dingTalk/api/v1/open/getDingUser?companyObject=" + company),
                Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()),
                Duration.ofSeconds(2), maxBytes);
        return new DingtalkDirectoryGateway(connection, HttpClient.newHttpClient(), CLOCK);
    }

    private static String response(String uuid) {
        return """
                {"ver":"test","code":100,"message":"ok","data":{"pageNum":1,"pageSize":1,"total":1,"list":[
                  {"uuid":%s,"userId":"ding-user-a","unionId":"union-a","name":"Fixture employee",
                   "mobile":"  ","email":"","active":false,"isFired":0,"updateTime":"2026-10-14 08:00:00"}
                ]}}
                """.formatted(uuid);
    }
}
