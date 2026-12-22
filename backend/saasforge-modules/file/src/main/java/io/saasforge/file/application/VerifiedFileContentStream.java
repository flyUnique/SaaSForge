package io.saasforge.file.application;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Exact-length, checksummed consumption with reference consistency rechecked before accepting EOF. */
final class VerifiedFileContentStream extends InputStream {
    private final InputStream source;
    private final long expectedBytes;
    private final String expectedChecksum;
    private final MessageDigest digest;
    private final Runnable beforeRead;
    private final Runnable onAccepted;
    private long readBytes;
    private boolean accepted;
    private boolean closed;

    VerifiedFileContentStream(InputStream source, long expectedBytes, String expectedChecksum,
            Runnable beforeRead, Runnable onAccepted) {
        this.source = Objects.requireNonNull(source, "source");
        this.expectedBytes = expectedBytes;
        this.expectedChecksum = expectedChecksum;
        this.beforeRead = beforeRead;
        this.onAccepted = onAccepted;
        try { this.digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    @Override
    public int read() throws IOException {
        byte[] single = new byte[1];
        return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        if (closed) throw new IOException("File content stream is closed");
        if (length == 0) return 0;
        beforeRead.run();
        if (accepted) return -1;
        int count;
        try { count = source.read(bytes, offset, (int) Math.min(length, expectedBytes - readBytes + 1)); }
        catch (IOException unavailable) { throw new IOException("File content stream failed"); }
        if (count < 0) {
            if (readBytes != expectedBytes || !HexFormat.of().formatHex(digest.digest()).equals(expectedChecksum))
                throw new FileValidationException("File content length or checksum mismatch");
            onAccepted.run();
            accepted = true;
            return -1;
        }
        readBytes += count;
        if (readBytes > expectedBytes) throw new FileValidationException("File content exceeds exact length");
        digest.update(bytes, offset, count);
        return count;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try { source.close(); }
        catch (IOException unavailable) { throw new IOException("File content stream close failed"); }
    }
}
