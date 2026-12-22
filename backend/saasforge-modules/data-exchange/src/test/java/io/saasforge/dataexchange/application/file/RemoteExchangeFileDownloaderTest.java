package io.saasforge.dataexchange.application.file;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RemoteExchangeFileDownloaderTest {

    @TempDir
    Path tempDir;

    @Test
    void boundedDownloadRejectsOversizedBytesClosesTheProviderAndRemovesThePartialFile() throws Exception {
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        var input = new java.io.FilterInputStream(new ByteArrayInputStream(new byte[129])) {
            public void close() throws IOException { closed.set(true); super.close(); }
        };
        var connection = new RecordingConnection(input);
        assertThatThrownBy(() -> RemoteExchangeFileDownloader.downloadBounded(url(connection), tempDir, "exchange-", ".xlsx", 128))
                .isInstanceOf(IOException.class).hasMessageContaining("byte limit");
        assertThat(closed).isTrue();
        try (var paths = Files.list(tempDir)) { assertThat(paths.toList()).isEmpty(); }
    }

    @Test
    void setsConnectAndReadTimeoutsBeforeCopying() throws Exception {
        RecordingConnection connection = new RecordingConnection(new ByteArrayInputStream("xlsx".getBytes()));

        Path downloaded = RemoteExchangeFileDownloader.download(url(connection), tempDir, "exchange-", ".xlsx");

        assertThat(connection.connectTimeout).isEqualTo(RemoteExchangeFileDownloader.CONNECT_TIMEOUT_MILLIS);
        assertThat(connection.readTimeout).isEqualTo(RemoteExchangeFileDownloader.READ_TIMEOUT_MILLIS);
        assertThat(Files.readString(downloaded)).isEqualTo("xlsx");
    }

    @Test
    void deletesTemporaryFileWhenCopyFails() throws Exception {
        RecordingConnection connection = new RecordingConnection(new FailingInputStream());

        assertThatThrownBy(() -> RemoteExchangeFileDownloader.download(url(connection), tempDir, "exchange-", ".xlsx"))
                .isInstanceOf(IOException.class);

        try (java.util.stream.Stream<Path> files = Files.list(tempDir)) {
            assertThat(files.toList()).isEmpty();
        }
    }

    private static URL url(URLConnection connection) throws Exception {
        return new URL(null, "mock://exchange-file", new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL ignored) {
                return connection;
            }
        });
    }

    private static final class RecordingConnection extends URLConnection {

        private final InputStream input;
        private int connectTimeout;
        private int readTimeout;

        private RecordingConnection(InputStream input) throws Exception {
            super(new URL("https://storage.example.test/file.xlsx"));
            this.input = input;
        }

        @Override
        public void connect() {
        }

        @Override
        public void setConnectTimeout(int timeout) {
            this.connectTimeout = timeout;
            super.setConnectTimeout(timeout);
        }

        @Override
        public void setReadTimeout(int timeout) {
            this.readTimeout = timeout;
            super.setReadTimeout(timeout);
        }

        @Override
        public InputStream getInputStream() {
            return input;
        }
    }

    private static final class FailingInputStream extends InputStream {

        @Override
        public int read() throws IOException {
            throw new IOException("copy failed");
        }
    }
}
