package io.saasforge.messaging.core;

import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerProbeHandle;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Owns concurrent probes and pending native cleanup independently of message sending. */
public final class MessagingProbeRegistry implements AutoCloseable {
    private final int capacity;
    private final List<BrokerProbeHandle> pending = new ArrayList<>();
    private int owned;
    private boolean closed;

    public MessagingProbeRegistry(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("positive Broker probe capacity required");
        this.capacity = capacity;
    }

    public void probe(BrokerClientFactory factory, ConnectionAccess access) {
        synchronized (pending) {
            if (closed || owned == capacity) throw new IllegalStateException("MESSAGING_PROBE_UNAVAILABLE");
            owned++;
        }
        BrokerProbeHandle handle = null;
        try {
            handle = Objects.requireNonNull(factory.openProbe(access));
            handle.check();
        } finally {
            if (!closeOwned(handle)) throw new IllegalStateException("MESSAGING_PROBE_CLOSE_PENDING");
        }
    }

    public void retryPending() {
        List<BrokerProbeHandle> retry;
        synchronized (pending) {
            retry = List.copyOf(pending);
            pending.clear();
        }
        retry.forEach(this::closeOwned);
    }

    private boolean closeOwned(BrokerProbeHandle handle) {
        if (tryClose(handle)) {
            synchronized (pending) { owned--; }
            return true;
        }
        synchronized (pending) {
            if (!closed) {
                pending.add(handle);
                return false;
            }
        }
        // The shared schedule has stopped. Give an in-flight shutdown one last exact-handle attempt.
        boolean completed = tryClose(handle);
        synchronized (pending) {
            if (completed) owned--;
            else pending.add(handle);
        }
        return completed;
    }

    private static boolean tryClose(BrokerProbeHandle handle) {
        try {
            if (handle != null) handle.close();
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    @Override public void close() {
        synchronized (pending) { closed = true; }
        retryPending();
    }
}
