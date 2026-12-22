package io.saasforge.ocr.adapter.provider;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class OcrHttpTransportTest {
    @ParameterizedTest
    @ValueSource(strings = {"HUAWEI", "LOCAL"})
    void networkTimeoutAndInterruptAreRetryableAndSanitized(String code) throws Exception {
        for (Exception original : java.util.List.of(new IOException("https://secret.example?token=secret"),
                new HttpTimeoutException("secret"), new InterruptedException("secret"))) {
            var client = mock(HttpClient.class);
            doThrow(original).when(client).send(any(), any());
            try {
                assertThatThrownBy(() -> OcrHttpTransport.post(client, URI.create("https://ocr.example.test"), new byte[0], Map.of(), Duration.ofSeconds(1), code))
                        .isInstanceOfSatisfying(ProviderException.class, failure -> {
                            assertThat(failure.retryable()).isTrue();
                            assertThat(failure.outcomeKnown()).isFalse();
                            assertThat(failure.errorCode()).startsWith(code + "_");
                            assertThat(failure).hasMessageNotContaining("secret");
                        });
                assertThat(Thread.currentThread().isInterrupted()).isEqualTo(original instanceof InterruptedException);
            } finally { Thread.interrupted(); }
        }
    }

    @Test void actualHttpRejectionIsACompletedResponse() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange -> { exchange.getRequestBody().readAllBytes(); exchange.sendResponseHeaders(401,-1); exchange.close(); });
        server.start();
        try {
            assertThatThrownBy(() -> OcrHttpTransport.post(HttpClient.newHttpClient(),URI.create("http://127.0.0.1:"+server.getAddress().getPort()),new byte[0],Map.of(),Duration.ofSeconds(5),"LOCAL"))
                    .isInstanceOfSatisfying(ProviderException.class,failure -> { assertThat(failure.outcomeKnown()).isTrue(); assertThat(failure.errorCode()).isEqualTo("LOCAL_HTTP_401"); });
        } finally { server.stop(0); }
    }

    @Test
    void oversizedChunkedResponseIsRejectedWithoutDraining() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            try (var body = exchange.getResponseBody()) { body.write(new byte[17 * 1024 * 1024]); }
            catch (IOException disconnected) { /* bounded reader closes early */ }
        });
        server.start();
        try {
            assertThatThrownBy(() -> OcrHttpTransport.post(HttpClient.newHttpClient(),
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()), new byte[0], Map.of(), Duration.ofSeconds(5), "LOCAL"))
                    .isInstanceOfSatisfying(ProviderException.class, failure -> {
                        assertThat(failure.errorCode()).isEqualTo("LOCAL_RESPONSE_TOO_LARGE");
                        assertThat(failure.retryable()).isFalse();
                    });
        } finally { server.stop(0); }
    }
}
