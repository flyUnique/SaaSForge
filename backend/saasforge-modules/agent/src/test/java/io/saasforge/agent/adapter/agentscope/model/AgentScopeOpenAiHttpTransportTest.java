package io.saasforge.agent.adapter.agentscope.model;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiEnvironmentGateway;
import io.saasforge.ai.core.AiModelProfile;
import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpTransportException;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentScopeOpenAiHttpTransportTest {
    @Test
    void usesTheConfiguredEnvironmentKeyOnlyOnTheExactAgentRoute() throws Exception {
        var authorization = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getRequestBody().readAllBytes();
                byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var gateway = new OpenAiEnvironmentGateway(base, "synthetic-agent-secret");
            var profile = new AiModelProfile("profile", "provider", "model", 16000, 2000);
            var transport = new AgentScopeOpenAiHttpTransport(gateway, profile, Duration.ofSeconds(5));

            assertThatThrownBy(() -> transport.execute(request(base + "/chat/completions")))
                    .isInstanceOf(HttpTransportException.class);
            assertThat(authorization.get()).isNull();
            transport.execute(request(base + "/v1/chat/completions"));
            assertThat(authorization.get()).isEqualTo("Bearer synthetic-agent-secret");
        } finally {
            server.stop(0);
        }
    }

    private static HttpRequest request(String url) {
        return HttpRequest.builder().method("POST").url(url)
                .header("Authorization", "Bearer sdk-placeholder")
                .body("""
                        {"model":"model"}
                        """)
                .build();
    }
}
