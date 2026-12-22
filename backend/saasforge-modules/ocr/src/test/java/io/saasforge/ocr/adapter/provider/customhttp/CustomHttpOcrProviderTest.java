package io.saasforge.ocr.adapter.provider.customhttp;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;

class CustomHttpOcrProviderTest {
    private final OcrProviderRequest request = new OcrProviderRequest(OcrRecognitionType.TABLE,
            URI.create("https://files.example.test/input.png"), "input.png", "image/png");

    @Test
    void retriesNetworkAndTimeoutButRestoresInterruption() throws Exception {
        var client = mock(HttpClient.class);
        var provider = provider(client, URI.create("https://ocr.example.test"));
        doThrow(new IOException("connection reset")).when(client).send(any(), any());
        failure(provider, "CUSTOM_HTTP_NETWORK_ERROR", true, false);
        doThrow(new HttpTimeoutException("timeout")).when(client).send(any(), any());
        failure(provider, "CUSTOM_HTTP_TIMEOUT", true, false);
        doThrow(new InterruptedException("cancelled")).when(client).send(any(), any());
        try {
            failure(provider, "CUSTOM_HTTP_INTERRUPTED", true, false);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally { Thread.interrupted(); }
    }

    @Test
    void boundsSuccessAndErrorResponsesAndSeparatesProtocolFailures() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            var body = new java.util.concurrent.atomic.AtomicReference<>("{\"documentType\":\"TABLE\",\"fields\":[{\"key\":\"total\",\"value\":\"1\",\"confidence\":0.9}],\"warnings\":[\"blurred\"]}");
            var status = new java.util.concurrent.atomic.AtomicInteger(200);
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status.get(), 0); // chunked, no Content-Length shortcut
                try (var out = exchange.getResponseBody()) { out.write(bytes); } catch (IOException cancelled) { }
            });
            server.start();
            var provider = provider(HttpClient.newHttpClient(), URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
            var result = provider.recognize(request);
            assertThat(result.documentType()).isEqualTo("TABLE");
            assertThat(result.fields()).containsExactly(new io.saasforge.ocr.domain.OcrField("total", "1", 0.9));
            assertThat(result.warnings()).containsExactly("blurred");
            assertThat(result.nativeEvidence().adapterCode()).isEqualTo("custom-http");
            assertThat(result.nativeEvidence().resolve("/documentType").asText()).isEqualTo("TABLE");
            body.set("invalid-json"); failure(provider, "CUSTOM_HTTP_INVALID_RESPONSE", false, true);
            status.set(429); failure(provider, "CUSTOM_HTTP_429", true, true);
            status.set(401); failure(provider, "CUSTOM_HTTP_401", false, true);
            body.set("x".repeat(16 * 1024 * 1024 + 1));
            for (int code : new int[]{200, 500}) { status.set(code); failure(provider, "CUSTOM_HTTP_RESPONSE_TOO_LARGE", false, false); }
        } finally { server.stop(0); }
    }

    @Test
    void unexpectedTransportRuntimeFailureDoesNotProveCompletion() throws Exception {
        var client = mock(HttpClient.class);
        doThrow(new IllegalArgumentException("transport failed without a response")).when(client).send(any(), any());
        failure(provider(client, URI.create("https://ocr.example.test")), "CUSTOM_HTTP_INVALID_RESPONSE", false, false);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"{", "{\"fields\":{}}", "null", "{\"fields\":[null]}", "{\"warnings\":[null]}"})
    void completedInvalidResponseHasDefiniteOutcome(String body) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            failure(provider(HttpClient.newHttpClient(), URI.create("http://127.0.0.1:" + server.getAddress().getPort())),
                    "CUSTOM_HTTP_INVALID_RESPONSE", false, true);
        } finally { server.stop(0); }
    }

    @Test
    void incompleteBodyRemainsUnknownDespiteReceivedSuccessHeaders() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 100);
            var out = exchange.getResponseBody();
            out.write('{'); out.flush();
            server.stop(0); // Force transport EOF; HttpServer's short fixed-body close alone can leave it open.
        });
        server.start();
        try {
            failure(provider(HttpClient.newHttpClient(), URI.create("http://127.0.0.1:" + server.getAddress().getPort())),
                    "CUSTOM_HTTP_NETWORK_ERROR", true, false);
        } finally { server.stop(0); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "987654321, true", "9.87654321e8, true", "'\"\\u003987654321\"', true", "9.87654322e8, false"
    })
    void checksCanonicalNumericEvidenceBeforeReturningIt(String echo, boolean rejected) throws IOException {
        String credential = "987654321";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ocr", exchange -> {
            try (exchange) {
                assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo(credential);
                exchange.getRequestBody().readAllBytes();
                byte[] body = ("{\"receipt\":" + echo + "}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/ocr");
            var route = new ProviderHttpCredentials.Route(71L, 1, MetadataOwner.global(),
                    ProviderHttpCredentials.Protocol.CUSTOM_OCR, "custom-http", endpoint);
            var port = mock(ProviderHttpCredentials.class);
            org.mockito.Mockito.when(port.use(any(), any())).thenAnswer(call ->
                    call.<java.util.function.Function<ProviderHttpCredentials.Lease, ?>>getArgument(1)
                            .apply(new ProviderHttpCredentials.Lease() {
                                @Override public Duration remaining() { return Duration.ofSeconds(5); }
                                @Override public String dispatch(java.net.URI endpoint, java.util.function.BooleanSupplier cancelled) { return credential; }
                                @Override public void requireNoEcho(String value) {
                                    if (value.contains(credential)) throw new ProviderHttpCredentials.Echo();
                                }
                                @Override public void returned() { }
                            }));
            var provider = new CustomHttpOcrProvider(HttpClient.newHttpClient(), new JsonMapper(), route, port, Duration.ofSeconds(5));
            var attempt = mock(ProviderHttpCredentials.Attempt.class);
            var input = new OcrProviderRequest(request.recognitionType(), request.fileUrl(), request.filename(),
                    request.contentType(), null, null, null, attempt);
            if (rejected) {
                assertThatThrownBy(() -> provider.recognize(input))
                        .isInstanceOfSatisfying(ProviderException.class, error -> {
                            assertThat(error.errorCode()).isEqualTo("CUSTOM_HTTP_RESPONSE_UNSAFE");
                            assertThat(error.getMessage()).doesNotContain(credential);
                        });
            } else {
                var evidence = provider.recognize(input).nativeEvidence();
                assertThat(evidence.payload()).isEqualTo("{\"receipt\":987654322}");
                assertThat(evidence.resolve("/receipt").isIntegralNumber()).isTrue();
            }
        } finally {
            server.stop(0);
        }
    }

    private CustomHttpOcrProvider provider(HttpClient client, URI uri) {
        return new CustomHttpOcrProvider(client, new JsonMapper(), uri, Duration.ofSeconds(5));
    }
    private void failure(CustomHttpOcrProvider provider, String code, boolean retryable, boolean outcomeKnown) {
        assertThatThrownBy(() -> provider.recognize(request)).isInstanceOfSatisfying(ProviderException.class, error -> {
            assertThat(error.errorCode()).isEqualTo(code); assertThat(error.retryable()).isEqualTo(retryable);
            assertThat(error.outcomeKnown()).isEqualTo(outcomeKnown);
        });
    }
}
