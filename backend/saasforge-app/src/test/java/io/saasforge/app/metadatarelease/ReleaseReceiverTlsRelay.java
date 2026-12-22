package io.saasforge.app.metadatarelease;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadatarelease.port.ReleaseReceiverProtocol;
import io.saasforge.testsupport.ControlledHttpsIdentity;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

final class ReleaseReceiverTlsRelay implements AutoCloseable {
    record Call(String method, String path, String keyDigest, String idempotencyKey, String bodyDigest, int size) {
        boolean authenticatedWith(String key) { return keyDigest.equals(digest(key)); }
    }

    private final HttpsServer server;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient upstream = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final URI receiver;
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final AtomicReference<Predicate<Call>> dropResponse = new AtomicReference<>(call -> false);
    private final AtomicReference<Function<Call, String>> identityOverride = new AtomicReference<>(call -> null);
    private final AtomicReference<Function<Call, URI>> route = new AtomicReference<>(call -> null);

    ReleaseReceiverTlsRelay(ControlledHttpsIdentity tls, URI receiver) {
        this.receiver = receiver;
        try {
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException failure) {
            throw new IllegalStateException("Test TLS relay unavailable", failure);
        }
        server.setExecutor(workers);
        server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
        server.createContext("/api/v1/metadata-releases/receiver/", this::exchange);
        server.start();
    }

    URI origin() { return URI.create("https://127.0.0.1:" + server.getAddress().getPort()); }
    List<Call> calls() { return List.copyOf(calls); }
    void dropResponses(Predicate<Call> predicate) { dropResponse.set(predicate); }
    void overrideIdentities(Function<Call, String> hook) { identityOverride.set(hook); }
    void route(Function<Call, URI> hook) { route.set(hook); }

    private void exchange(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] bytes = exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getRawPath();
            String key = exchange.getRequestHeaders().getFirst("X-Api-Key");
            var call = new Call(exchange.getRequestMethod(), path, digest(key),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"), Sha256Digests.bytes(bytes), bytes.length);
            calls.add(call);
            if (exchange.getRequestHeaders().getFirst("Authorization") != null) throw new AssertionError("Unexpected Authorization header");
            if (path.endsWith("/bundles") && key != null && new String(bytes, StandardCharsets.UTF_8).contains(key)) {
                throw new AssertionError("API Key leaked into the portable bundle");
            }
            URI selected = route.get().apply(call);
            var request = HttpRequest.newBuilder((selected == null ? receiver : selected).resolve(path)).timeout(Duration.ofSeconds(15));
            for (String name : List.of("X-Api-Key", "Idempotency-Key", "Content-Type", "Accept",
                    ReleaseReceiverProtocol.VERSION_HEADER, ReleaseReceiverProtocol.ENVIRONMENT_HEADER, ReleaseReceiverProtocol.APP_HEADER)) {
                String value = exchange.getRequestHeaders().getFirst(name);
                if (value != null) request.header(name, value);
            }
            var response = upstream.send(request.method(call.method(), bytes.length == 0
                    ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(bytes)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (dropResponse.get().test(call)) return;
            String override = path.endsWith("/identity") ? identityOverride.get().apply(call) : null;
            byte[] responseBytes = override == null ? response.body() : override.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            response.headers().firstValue(ReleaseReceiverProtocol.VERSION_HEADER)
                    .ifPresent(value -> exchange.getResponseHeaders().set(ReleaseReceiverProtocol.VERSION_HEADER, value));
            exchange.sendResponseHeaders(response.statusCode(), responseBytes.length);
            exchange.getResponseBody().write(responseBytes);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private static String digest(String key) {
        return Sha256Digests.bytes((key == null ? "" : key).getBytes(StandardCharsets.UTF_8));
    }

    @Override public void close() {
        server.stop(0);
        workers.close();
    }
}
