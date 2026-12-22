package io.saasforge.fileparsing.port;

import java.net.URI;
import java.util.Arrays;
import java.util.Objects;

public interface FileParseUrlDownloader {
    Download download(URI source);
    record Download(String contentType, byte[] bytes) {
        public Download { contentType = Objects.requireNonNull(contentType); bytes = Arrays.copyOf(Objects.requireNonNull(bytes), bytes.length); }
        @Override public byte[] bytes() { return Arrays.copyOf(bytes, bytes.length); }
        @Override public String toString() { return "Download[contentType=" + contentType + ", byteCount=" + bytes.length + "]"; }
    }
}
