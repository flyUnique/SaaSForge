package io.saasforge.managedfunction.adapter.remote;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class DirectHttpAuthenticationIntegrationTest {
    @Test
    void sendsCredentialOnlyToItsTrustedEndpointAndRejectsMissingCredential() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/invoke", exchange -> {
            calls.incrementAndGet();
            boolean authorized = "Bearer local-test-token".equals(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "{\"schemaVersion\":\"v1\",\"executionStatus\":\"COMPLETED\",\"output\":{\"ok\":true}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(authorized ? 200 : 401, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/invoke");
            var target = new ManagedFunctionTargetSnapshot(
                    "test",
                    io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                    ManagedFunctionTransport.DIRECT_HTTP,
                    InvocationMode.SYNC,
                    1,
                    true,
                    null,
                    null,
                    null,
                    null,
                    endpoint,
                    io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                    Duration.ofSeconds(2),
                    "v1"
            );
            var invoker = new DirectHttpRemoteFunctionInvoker(HttpClient.newHttpClient(),
                    new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()), allowed -> { });
            assertThat(invoker.invoke(target,
                new byte[0],
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty())).isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
            var credentials = ManagedFunctionTransportHeaders.empty().withBearerToken(endpoint, "local-test-token");
            assertThat(invoker.invoke(target,
                new byte[0],
                false,
                credentials)).isInstanceOf(ManagedFunctionInvocationOutcome.Completed.class);
            var mismatched = ManagedFunctionTransportHeaders.empty().withBearerToken(URI.create("https://other.test/invoke"), "local-test-token");
            assertThat(invoker.invoke(target,
                new byte[0],
                false,
                mismatched)).isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
            assertThat(calls).hasValue(2);
            assertThat(credentials.toString()).doesNotContain("local-test-token");
        } finally {
            server.stop(0);
        }
    }
}
