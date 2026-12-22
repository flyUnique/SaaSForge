package io.saasforge.file.adapter.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.file.adapter.storage.minio.MinioObjectStoragePort;
import io.saasforge.file.adapter.storage.tencent.TencentCosObjectStoragePort;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.port.ObjectStoragePort;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/** Real SDKs against a local storage protocol endpoint, including a server that ignores Range. */
class BoundedNativeStorageTest {
    @Test
    void minioBoundsActualStreamAndDoesNotDrainOversizedBody() throws Exception {
        try (var server = new Protocol()) {
            var client =
                    io.minio.MinioClient.builder()
                            .endpoint(server.url())
                            .credentials("fixture-access", "fixture-secret-key")
                            .build();
            client.setTimeout(2000, 2000, 2000);
            try (var storage = new MinioObjectStoragePort(client, properties())) {
                verify(storage, server);
            }
            client.close();
        }
    }

    @Test
    void cosBoundsActualStreamAndAbortsOversizedBody() throws Exception {
        try (var server = new Protocol()) {
            var config =
                    new com.qcloud.cos.ClientConfig(
                            new com.qcloud.cos.region.Region("ap-shanghai"));
            config.setHttpProtocol(com.qcloud.cos.http.HttpProtocol.http);
            String endpoint = "127.0.0.1:" + server.server.getLocalPort();
            config.setEndpointBuilder(
                    new com.qcloud.cos.endpoint.UserSpecifiedEndpointBuilder(endpoint, endpoint));
            config.setSocketTimeout(2000);
            config.setConnectionTimeout(2000);
            config.setMaxErrorRetry(0);
            var client =
                    new com.qcloud.cos.COSClient(
                            new com.qcloud.cos.auth.BasicCOSCredentials(
                                    "fixture-access", "fixture-secret-key"),
                            config);
            try {
                var port = new TencentCosObjectStoragePort(client, properties());
                verify(port, server);
                int requests = server.requests.get();
                assertThatThrownBy(() -> port.openObjectBounded("redirect",4))
                        .isInstanceOf(FileStorageException.class).hasMessage("failed bounded Tencent COS stream").hasNoCause();
                assertThat(server.requests.get()).isEqualTo(requests+1);
            } finally {
                client.shutdown();
            }
        }
    }

    @Test
    void missingMinioRegionFailsBeforeAnyNetworkAndDoesNotRetainCredentials() throws Exception {
        try (var server = new Protocol();
                var client =
                        io.minio.MinioClient.builder()
                                .endpoint(server.url())
                                .credentials("fixture-access", "fixture-secret-key")
                                .build();
                var storage = new MinioObjectStoragePort(client, new FileProperties())) {
            assertThatThrownBy(() -> storage.getObjectBounded("small", 4))
                    .isInstanceOf(FileStorageException.class)
                    .hasMessage("native MinIO region is unavailable")
                    .hasNoCause();
            assertThat(server.requests.get()).isZero();
        }
    }

    @Test
    void minioDoesNotFollowRedirectsOrExposeSignedUrlErrors() throws Exception {
        try (var server = new Protocol();
                var client =
                        io.minio.MinioClient.builder()
                                .endpoint(server.url())
                                .credentials("fixture-access", "fixture-secret-key")
                                .build();
                var storage = new MinioObjectStoragePort(client, properties())) {
            assertThatThrownBy(() -> storage.getObjectBounded("redirect", 4))
                    .isInstanceOf(FileStorageException.class)
                    .hasMessage("failed bounded MinIO read")
                    .hasNoCause();
            assertThat(server.requests.get()).isEqualTo(1);
        }
    }

    @Test
    void minioDoesNotReuseAConnectionThatCanGoStaleWhileAwaitingBusinessConfirmation() throws Exception {
        try (var server = new StaleConnectionProtocol();
                var client =
                        io.minio.MinioClient.builder()
                                .endpoint(server.url())
                                .credentials("fixture-access", "fixture-secret-key")
                                .build();
                var storage = new MinioObjectStoragePort(client, properties())) {
            assertThat(storage.getObjectBounded("small", 4).content())
                    .containsExactly((byte) 't', (byte) 'e', (byte) 'x', (byte) 't');

            assertThat(storage.getObjectBounded("small", 4).content())
                    .containsExactly((byte) 't', (byte) 'e', (byte) 'x', (byte) 't');

            assertThat(server.connections.get()).isEqualTo(2);
        }
    }

    private void verify(ObjectStoragePort port, Protocol server) throws Exception {
        assertThat(port.getObjectBounded("small", 4).content())
                .containsExactly((byte) 't', (byte) 'e', (byte) 'x', (byte) 't');
        long start = System.nanoTime();
        assertThatThrownBy(() -> port.getObjectBounded("large", 4))
                .isInstanceOf(FileStorageException.class)
                .hasNoCause();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(server.written.get()).isLessThan(64 * 1024 * 1024);
        assertThat(server.range).isEqualTo("bytes=0-4");
        assertThat(server.requests.get()).isEqualTo(2);
        try (var stream = port.openObjectBounded("small", 4)) {
            assertThat(stream.readAllBytes()).containsExactly((byte) 't', (byte) 'e', (byte) 'x', (byte) 't');
        }
        try (var stream = port.openObjectBounded("large", 4)) {
            assertThatThrownBy(stream::readAllBytes).isInstanceOf(java.io.IOException.class).hasNoCause();
        }
        assertThat(server.range).isEqualTo("bytes=0-4");
        assertThatThrownBy(() -> port.openObjectBounded("large", 128 * 1024 * 1024 + 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private FileProperties properties() {
        var p = new FileProperties();
        p.getStorage().setBucket("fixture-bucket");
        p.getStorage().setMinioRegion("us-east-1");
        return p;
    }

    private static final class Protocol implements AutoCloseable {
        final java.net.ServerSocket server;
        final java.util.concurrent.ExecutorService executor =
                java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        final AtomicInteger written = new AtomicInteger();
        final AtomicInteger requests = new AtomicInteger();
        volatile String range;

        Protocol() throws Exception {
            server = new java.net.ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"));
            executor.submit(
                    () -> {
                        while (!server.isClosed()) {
                            try {
                                var socket = server.accept();
                                executor.submit(() -> serve(socket));
                            } catch (java.io.IOException closed) {
                                break;
                            }
                        }
                    });
        }

        private void serve(java.net.Socket socket) {
            try (socket) {
                var reader =
                        new java.io.BufferedReader(
                                new java.io.InputStreamReader(
                                        socket.getInputStream(),
                                        java.nio.charset.StandardCharsets.US_ASCII));
                String request = reader.readLine();
                requests.incrementAndGet();
                String header;
                while ((header = reader.readLine()) != null && !header.isEmpty()) {
                    if (header.toLowerCase(java.util.Locale.ROOT).startsWith("range:"))
                        range = header.substring(6).trim();
                }
                if (request.contains("/redirect")) {
                    socket.getOutputStream()
                            .write(
                                    ("HTTP/1.1 302 Found\r\nLocation: "
                                                    + url()
                                                    + "/small\r\n"
                                                    + "Content-Length: 0\r\n"
                                                    + "Connection: close\r\n\r\n")
                                            .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    return;
                }
                boolean small = request.contains("/small");
                int length = small ? 4 : 64 * 1024 * 1024;
                // COS 5.x stores case-preserved header keys, then looks up canonical
                // Content-Length.
                // Emit real service casing; JDK HttpServer normalizes it to Content-length.
                var out = socket.getOutputStream();
                out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Length: "
                                        + length
                                        + "\r\n"
                                        + "Content-Type: text/plain\r\n"
                                        + "Connection: close\r\n\r\n")
                                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                if (small) out.write(new byte[] {'t', 'e', 'x', 't'});
                else {
                    byte[] block = new byte[8192];
                    while (written.get() < length) {
                        out.write(block);
                        written.addAndGet(block.length);
                    }
                }
            } catch (java.io.IOException closed) {
                /* Client abort is required for the oversized body. */
            }
        }

        String url() {
            return "http://127.0.0.1:" + server.getLocalPort();
        }

        @Override
        public void close() throws Exception {
            server.close();
            executor.shutdownNow();
        }
    }

    private static final class StaleConnectionProtocol implements AutoCloseable {
        private final java.net.ServerSocket server;
        private final java.util.concurrent.ExecutorService executor =
                java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        private final AtomicInteger connections = new AtomicInteger();

        private StaleConnectionProtocol() throws Exception {
            server = new java.net.ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"));
            executor.submit(
                    () -> {
                        while (!server.isClosed()) {
                            try {
                                var socket = server.accept();
                                int connectionNumber = connections.incrementAndGet();
                                executor.submit(() -> serve(socket, connectionNumber));
                            } catch (java.io.IOException closed) {
                                break;
                            }
                        }
                    });
        }

        private void serve(java.net.Socket socket, int connectionNumber) {
            try (socket) {
                var reader =
                        new java.io.BufferedReader(
                                new java.io.InputStreamReader(
                                        socket.getInputStream(),
                                        java.nio.charset.StandardCharsets.US_ASCII));
                if (!readRequest(reader)) return;
                writeSuccess(socket, connectionNumber == 1 ? "keep-alive" : "close");
                if (connectionNumber == 1) {
                    readRequest(reader);
                }
            } catch (java.io.IOException closed) {
                /* The first connection intentionally closes without answering its second request. */
            }
        }

        private static boolean readRequest(java.io.BufferedReader reader) throws java.io.IOException {
            if (reader.readLine() == null) return false;
            String header;
            while ((header = reader.readLine()) != null && !header.isEmpty()) {
                // Consume the complete request before responding or intentionally disconnecting.
            }
            return header != null;
        }

        private static void writeSuccess(java.net.Socket socket, String connection) throws java.io.IOException {
            socket.getOutputStream()
                    .write(
                            ("HTTP/1.1 200 OK\r\n"
                                            + "Content-Length: 4\r\n"
                                            + "Content-Type: text/plain\r\n"
                                            + "Connection: "
                                            + connection
                                            + "\r\n\r\ntext")
                                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
        }

        private String url() {
            return "http://127.0.0.1:" + server.getLocalPort();
        }

        @Override
        public void close() throws Exception {
            server.close();
            executor.shutdownNow();
        }
    }
}
