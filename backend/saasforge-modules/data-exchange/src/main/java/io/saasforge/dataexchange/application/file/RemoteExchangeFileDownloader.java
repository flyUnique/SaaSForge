package io.saasforge.dataexchange.application.file;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class RemoteExchangeFileDownloader {

    static final int CONNECT_TIMEOUT_MILLIS = 3_000;
    static final int READ_TIMEOUT_MILLIS = 10_000;

    private RemoteExchangeFileDownloader() {
    }

    public static Path download(URI uri, String prefix, String suffix) throws IOException {
        return download(uri.toURL(), Path.of(System.getProperty("java.io.tmpdir")), prefix, suffix);
    }

    static Path download(URL url, Path directory, String prefix, String suffix) throws IOException {
        return download(url, directory, prefix, suffix, null);
    }

    public static Path downloadBounded(URI uri, String prefix, String suffix, int maxBytes) throws IOException {
        return downloadBounded(uri.toURL(), Path.of(System.getProperty("java.io.tmpdir")), prefix, suffix, maxBytes);
    }

    static Path downloadBounded(URL url, Path directory, String prefix, String suffix, int maxBytes) throws IOException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("file byte limit must be positive");
        }
        return download(url, directory, prefix, suffix, maxBytes);
    }

    private static Path download(URL url, Path directory, String prefix, String suffix, Integer maxBytes) throws IOException {
        Path target = Files.createTempFile(directory, prefix, suffix);
        boolean completed = false;
        try {
            URLConnection connection = url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
            connection.setReadTimeout(READ_TIMEOUT_MILLIS);
            try (InputStream inputStream = connection.getInputStream()) {
                if (maxBytes == null) {
                    Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    try (OutputStream output = Files.newOutputStream(target)) {
                        byte[] buffer = new byte[8_192];
                        long copied = 0;
                        int count;
                        while ((count = inputStream.read(buffer)) != -1) {
                            copied += count;
                            if (copied > maxBytes) {
                                throw new IOException("file byte limit exceeded");
                            }
                            output.write(buffer, 0, count);
                        }
                    }
                }
            }
            completed = true;
            return target;
        } finally {
            if (!completed) {
                Files.deleteIfExists(target);
            }
        }
    }
}
