package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.REQUEST_DIGEST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpSandboxFunctionRuntimeTransportTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void rejectsRedirectAndRedactsEverySensitiveHeader() throws Exception {
        URI endpoint = startServer(307, new byte[0], "https://attacker.example/steal");
        SandboxFunctionRuntimeAccess access = SandboxFunctionRuntimeAccess.loopbackHttp(
                endpoint,
                List.of(
                        SandboxFunctionRuntimeHeader.authorization("Bearer bearer-secret"),
                        SandboxFunctionRuntimeHeader.sessionAffinity("X-Fc-Instance-Id", "affinity-secret"),
                        SandboxFunctionRuntimeHeader.sessionAffinity("Cookie", "SESSION=secret")));
        var transport = new HttpSandboxFunctionRuntimeTransport(
                access,
                Clock.fixed(Instant.parse("2026-09-11T12:00:00Z"), ZoneOffset.UTC),
                1024);

        assertThatThrownBy(() -> transport.exchange(call(Instant.parse("2026-09-11T12:01:00Z"))))
                .hasMessageContaining("redirect");
        assertThat(access.toString())
                .doesNotContain("bearer-secret")
                .doesNotContain("affinity-secret")
                .doesNotContain("SESSION=secret");
    }

    @Test
    void rejectsReservedDuplicateAndCrlfHeadersAndEndpointMismatch() {
        assertThatThrownBy(() -> SandboxFunctionRuntimeHeader.sessionAffinity("Host", "runtime.example"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SandboxFunctionRuntimeHeader.sessionAffinity("X-Session", "ok\r\nInjected: yes"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SandboxFunctionRuntimeAccess.https(
                URI.create("https://runtime.example/operations"),
                List.of(
                        SandboxFunctionRuntimeHeader.sessionAffinity("X-Session", "one"),
                        SandboxFunctionRuntimeHeader.sessionAffinity("x-session", "two"))))
                .hasMessageContaining("duplicate");

        SandboxFunctionRuntimeAccess access = SandboxFunctionRuntimeAccess.https(
                URI.create("https://runtime.example/operations"),
                List.of());
        assertThatThrownBy(() -> access.requireSameEndpoint(URI.create("https://other.example/operations")))
                .hasMessageContaining("endpoint");
    }

    @Test
    void rejectsExpiredDeadlineAndOversizedResponse() throws Exception {
        URI endpoint = startServer(200, "0123456789".getBytes(StandardCharsets.UTF_8), null);
        var transport = new HttpSandboxFunctionRuntimeTransport(
                SandboxFunctionRuntimeAccess.loopbackHttp(endpoint, List.of()),
                Clock.fixed(Instant.parse("2026-09-11T12:00:00Z"), ZoneOffset.UTC),
                4);

        assertThatThrownBy(() -> transport.exchange(call(Instant.parse("2026-09-11T11:59:59Z"))))
                .hasMessageContaining("deadline");
        assertThatThrownBy(() -> transport.exchange(call(Instant.parse("2026-09-11T12:01:00Z"))))
                .hasMessageContaining("response body");
    }

    @Test
    void accessDigestIsStableButDoesNotExposeHeaderValues() {
        SandboxFunctionRuntimeAccess first = SandboxFunctionRuntimeAccess.https(
                URI.create("https://runtime.example/operations?signature=secret"),
                List.of(SandboxFunctionRuntimeHeader.signedAccess("X-OpenSandbox-Token", "value")));
        SandboxFunctionRuntimeAccess second = SandboxFunctionRuntimeAccess.https(
                URI.create("https://runtime.example/operations?signature=secret"),
                List.of(SandboxFunctionRuntimeHeader.signedAccess("X-OpenSandbox-Token", "value")));

        assertThat(first.bindingDigest()).isEqualTo(second.bindingDigest());
        assertThat(first.toString()).doesNotContain("secret").doesNotContain("value");
    }

    private URI startServer(int status, byte[] response, String location) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/operations", exchange -> {
            if (location != null) {
                exchange.getResponseHeaders().set("Location", location);
            }
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/operations");
    }

    private SandboxFunctionRuntimeCall call(Instant deadline) {
        return new SandboxFunctionRuntimeCall(
                SandboxOperationType.SANDBOX_INSPECT,
                "{}".getBytes(StandardCharsets.UTF_8),
                deadline,
                REQUEST_DIGEST,
                null);
    }
}
