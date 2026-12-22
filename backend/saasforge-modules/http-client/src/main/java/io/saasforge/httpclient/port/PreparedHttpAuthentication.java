package io.saasforge.httpclient.port;

import javax.net.ssl.SSLContext;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;

/** Owned by one invocation and closed on every exit, including failed admission. */
public final class PreparedHttpAuthentication implements AutoCloseable {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PreparedHttpAuthentication.class);
    private Map<String, String> headers;
    private SSLContext tlsContext;
    private Runnable admission;
    private IntConsumer responseObserver;
    private Runnable cleanup;
    private boolean consumed;

    public PreparedHttpAuthentication(Map<String, String> headers, SSLContext tlsContext, Runnable admission,
            IntConsumer responseObserver, Runnable cleanup) {
        this.headers = Map.copyOf(headers);
        this.tlsContext = tlsContext;
        this.admission = Objects.requireNonNull(admission);
        this.responseObserver = Objects.requireNonNull(responseObserver);
        this.cleanup = Objects.requireNonNull(cleanup);
    }

    public static PreparedHttpAuthentication empty() {
        return new PreparedHttpAuthentication(Map.of(), null, () -> { }, s -> { }, () -> { });
    }

    public synchronized Map<String, String> headers() { requireOpen(); return headers; }
    public synchronized SSLContext tlsContext() { requireOpen(); return tlsContext; }
    public synchronized void admitDispatch() {
        requireOpen();
        if (consumed) throw new IllegalStateException("HTTP_AUTHENTICATION_CONSUMED");
        consumed = true;
        admission.run();
    }
    public synchronized void responseReceived(int statusCode) { requireOpen(); responseObserver.accept(statusCode); }
    private void requireOpen() {
        if (cleanup == null) throw new IllegalStateException("HTTP_AUTHENTICATION_CLOSED");
    }

    @Override public synchronized void close() {
        if (cleanup == null) return;
        var close = cleanup;
        cleanup = null;
        headers = Map.of();
        tlsContext = null;
        admission = null;
        responseObserver = null;
        try { close.run(); }
        catch (RuntimeException cleanupFailure) { log.warn("HTTP_AUTHENTICATION_CLEANUP_FAILED"); }
    }
    @Override public String toString() { return "PreparedHttpAuthentication[REDACTED]"; }
}
