package io.saasforge.cache.adapter.scheduling;

import io.saasforge.cache.application.CachePolicyRefreshService;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CachePolicyPoller implements AutoCloseable {
    private final CachePolicyRefreshService service;
    private final Duration interval;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("cache-policy-refresh").factory());
    private final AtomicBoolean queued = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    public CachePolicyPoller(CachePolicyRefreshService service, Duration interval) {
        if (interval.toMillis() < 100) throw new IllegalArgumentException("Cache policy interval too short");
        this.service = service; this.interval = interval;
    }
    public void start() { executor.execute(this::poll); }
    public void requestRefresh() {
        if (!closed.get() && queued.compareAndSet(false, true)) executor.execute(() -> {
            try { service.refresh(); } finally { queued.set(false); }
        });
    }
    private void poll() {
        if (closed.get()) return;
        service.refresh();
        long delay = Math.max(100, (long) (interval.toMillis() * ThreadLocalRandom.current().nextDouble(0.9, 1.1)));
        if (!closed.get()) executor.schedule(this::poll, delay, TimeUnit.MILLISECONDS);
    }
    @Override public void close() { closed.set(true); executor.shutdownNow(); }
}
