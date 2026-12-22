package io.saasforge.file.adapter.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/** Providers read at most one sentinel byte beyond the explicit limit and never drain a rejected body. */
public final class BoundedStorageInputStream extends InputStream {
    private final InputStream source;
    private final int limit;
    private final Runnable release;
    private long count;
    private boolean closed;

    public BoundedStorageInputStream(InputStream source, int limit, Runnable release) {
        if (limit < 1 || limit > 128 * 1024 * 1024) throw new IllegalArgumentException("invalid bounded stream limit");
        this.source = Objects.requireNonNull(source, "source");
        this.limit = limit;
        this.release = Objects.requireNonNull(release, "release");
    }

    @Override
    public int read() throws IOException {
        byte[] value = new byte[1];
        return read(value, 0, 1) < 0 ? -1 : value[0] & 255;
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        if (closed) throw new IOException("Storage stream is closed");
        if (length == 0) return 0;
        if (count > limit) throw new IOException("Stored object exceeds stream limit");
        int result;
        try { result = source.read(bytes, offset, (int) Math.min(length, limit - count + 1)); }
        catch (IOException unavailable) { throw new IOException("Bounded storage read failed"); }
        if (result > 0 && (count += result) > limit) throw new IOException("Stored object exceeds stream limit");
        return result;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        // The provider controls abort/response closure; closing a COS source alone may drain it.
        try { release.run(); }
        catch (RuntimeException unavailable) { throw new IOException("Bounded storage close failed"); }
    }
}
