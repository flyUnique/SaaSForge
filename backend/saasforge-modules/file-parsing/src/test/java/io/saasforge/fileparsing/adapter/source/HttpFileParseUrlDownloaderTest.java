package io.saasforge.fileparsing.adapter.source;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpFileParseUrlDownloaderTest {
    @Test
    void downloadsSignedUrlWithoutLeakingSignatureAndRejectsEveryRedirect() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/file", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            byte[] value = "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, value.length); exchange.getResponseBody().write(value); exchange.close();
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location", "http://unapproved.invalid/file?secret=credential");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.start();
        try {
            var downloader = downloader(100, Duration.ofSeconds(2), true);
            URI source = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/file?signature=credential");
            var downloaded = downloader.download(source);
            assertThat(downloaded.bytes()).isEqualTo("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThat(downloaded.contentType()).isEqualTo("text/plain");
            assertThat(downloaded.toString()).doesNotContain("credential", "signature");
            assertThatThrownBy(() -> downloader.download(source.resolve("/redirect"))).hasMessageContaining("host").hasMessageNotContaining("credential");
            assertThatThrownBy(() -> downloader(3, Duration.ofSeconds(2), true).download(source)).hasMessageContaining("byte limit");
            assertThatThrownBy(() -> downloader(100, Duration.ofSeconds(2), false).download(source)).hasMessageContaining("address");
        } finally { server.stop(0); }
    }

    @Test
    void rejectsProtocolUserInfoUnregisteredHostsAndSanitizesErrors() {
        var downloader = downloader(100, Duration.ofMillis(100), false);
        for (String url : new String[]{"file:///tmp/test", "http://user:credential@127.0.0.1/file", "https://unapproved.invalid/path?signature=credential"}) {
            assertThatThrownBy(() -> downloader.download(URI.create(url))).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("credential").hasMessageNotContaining("signature");
        }
    }

    @Test
    void enforcesTotalTimeoutAndRedirectLimit() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            try { Thread.sleep(500); exchange.sendResponseHeaders(200, 1); exchange.getResponseBody().write(1); }
            catch (Exception ignored) { } finally { exchange.close(); }
        });
        server.createContext("/loop", exchange -> {
            exchange.getResponseHeaders().set("Location", "/loop"); exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.start();
        try {
            URI source = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            assertThatThrownBy(() -> downloader(100, Duration.ofMillis(50), true).download(source.resolve("/slow")))
                    .hasMessageContaining("failed or timed out");
            assertThatThrownBy(() -> downloader(100, Duration.ofSeconds(3), true).download(source.resolve("/loop")))
                    .hasMessageContaining("redirect limit");
        } finally { server.stop(0); }
    }

    @Test
    void abortsAnOversizedChunkedBodyWithoutDrainingTheRemainingPayload() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/large", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            try {
                exchange.sendResponseHeaders(200, 0);
                for (int index = 0; index < 60; index++) {
                    exchange.getResponseBody().write('x'); exchange.getResponseBody().flush(); Thread.sleep(20);
                }
            } catch (Exception disconnected) { } finally { exchange.close(); }
        });
        server.start();
        try {
            URI source = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/large");
            long started = System.nanoTime();
            assertThatThrownBy(() -> downloader(3, Duration.ofSeconds(3), true).download(source)).hasMessageContaining("byte limit");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(700));
        } finally { server.stop(0); }
    }

    private static HttpFileParseUrlDownloader downloader(long bytes, Duration timeout, boolean privateAllowed) {
        return new HttpFileParseUrlDownloader(new HttpFileParseUrlDownloader.Policy(Set.of("127.0.0.1"), bytes, timeout, 2, privateAllowed));
    }
}
