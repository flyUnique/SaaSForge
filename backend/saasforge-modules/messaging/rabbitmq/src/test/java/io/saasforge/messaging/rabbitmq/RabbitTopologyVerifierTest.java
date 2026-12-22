package io.saasforge.messaging.rabbitmq;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RabbitTopologyVerifierTest {
    @Test void checksExistingBindingWithoutAnyWriteAndRejectsMissingBinding() throws Exception {
        var requests = new ArrayList<String>(); var response = new AtomicReference<>("[{\"source\":\"jobs\",\"destination\":\"app-11-sub-401-stable\",\"destination_type\":\"queue\",\"routing_key\":\"work\"}]");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().toASCIIString());
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) { body.write(bytes); }
        }); server.start();
        try {
            var settings = new RabbitConnectionSettings(List.of("broker:5672"), "/isolated", false, Duration.ofSeconds(2), "http://127.0.0.1:" + server.getAddress().getPort());
            var credentials = new BrokerCredentials(MessagingCredentialKind.USERNAME_PASSWORD, "user", "password");
            new RabbitTopologyVerifier().verify(settings, credentials, RabbitMessageListenerEndpointTest.subscription());
            response.set("[]");
            assertThatThrownBy(() -> new RabbitTopologyVerifier().verify(settings, credentials, RabbitMessageListenerEndpointTest.subscription()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Binding");
            assertThat(requests).containsExactly("GET /api/bindings/%2Fisolated/e/jobs/q/app-11-sub-401-stable", "GET /api/bindings/%2Fisolated/e/jobs/q/app-11-sub-401-stable");
        } finally { server.stop(0); }
    }
    @Test void keepsDotVhostInItsOwnPathSegmentAndNeverFollowsARedirect() throws Exception {
        var path = new AtomicReference<String>();
        var redirects = new java.util.concurrent.atomic.AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api", request -> {
            path.set(request.getRequestURI().getRawPath());
            request.getResponseHeaders().set("Location", "/redirected");
            request.sendResponseHeaders(302, -1);
            request.close();
        });
        server.createContext("/redirected", request -> {
            redirects.incrementAndGet();
            request.sendResponseHeaders(200, -1);
            request.close();
        });
        server.start();
        try {
            var settings = new RabbitConnectionSettings(List.of("broker:5672"), "..", false, Duration.ofSeconds(2),
                    "http://127.0.0.1:" + server.getAddress().getPort());
            var subscription = RabbitMessageListenerEndpointTest.subscription();
            assertThatThrownBy(() -> new RabbitTopologyVerifier().verify(settings,
                    new BrokerCredentials("USERNAME_PASSWORD", "ambiguous:name", "synthetic-secret"), subscription))
                    .hasMessage("RabbitMQ management Basic credentials invalid");
            assertThat(path.get()).isNull();
            assertThatThrownBy(() -> new RabbitTopologyVerifier().verify(settings,
                    new BrokerCredentials("USERNAME_PASSWORD", "user", "synthetic-secret"), subscription))
                    .hasMessage("RabbitMQ Binding lookup failed");
            assertThat(path.get()).isEqualTo("/api/bindings/%2E%2E/e/jobs/q/app-11-sub-401-stable");
            assertThat(redirects.get()).isZero();
        } finally { server.stop(0); }
    }

    @Test void boundsTheWholeResponseIncludingAStalledBody() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = "[]".getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200, bytes.length);
            try { Thread.sleep(1200); try (var body = exchange.getResponseBody()) { body.write(bytes); } }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }); server.start();
        try {
            var settings = new RabbitConnectionSettings(List.of("broker:5672"), "/isolated", false, Duration.ofMillis(100), "http://127.0.0.1:" + server.getAddress().getPort());
            long started = System.nanoTime();
            assertThatThrownBy(() -> new RabbitTopologyVerifier().verify(settings,
                    new BrokerCredentials(MessagingCredentialKind.USERNAME_PASSWORD, "user", "password"), RabbitMessageListenerEndpointTest.subscription()))
                    .isInstanceOf(RuntimeException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        } finally { server.stop(0); }
    }
}
