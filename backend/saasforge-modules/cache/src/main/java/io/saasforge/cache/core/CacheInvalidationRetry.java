package io.saasforge.cache.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/** Best-effort bounded retries; hard TTL remains the correctness bound after exhaustion or process loss. */
public final class CacheInvalidationRetry implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(CacheInvalidationRetry.class);
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("cache-invalidation-retry").factory());
    private final AtomicInteger pending = new AtomicInteger();
    private final LongAdder exhausted = new LongAdder();
    private final int maximumPending;
    private final int maximumAttempts;
    private final Duration delay;

    public CacheInvalidationRetry(int maximumPending, int maximumAttempts, Duration delay) {
        if (maximumPending < 1 || maximumAttempts < 1 || delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException("Invalid invalidation retry limits");
        }
        this.maximumPending = maximumPending;
        this.maximumAttempts = maximumAttempts;
        this.delay = delay;
    }

    public void execute(Runnable action) {
        if (pending.incrementAndGet() > maximumPending) {
            pending.decrementAndGet();
            exhausted.increment();
            LOG.warn("Cache invalidation retry capacity reached; hard TTL bounds stale entries");
            return;
        }
        attempt(action, 1);
    }

    private void attempt(Runnable action, int number) {
        try {
            action.run();
            pending.decrementAndGet();
        } catch (RuntimeException failure) {
            if (number >= maximumAttempts || executor.isShutdown()) {
                pending.decrementAndGet();
                exhausted.increment();
                LOG.warn("Cache invalidation retries exhausted ({}); hard TTL bounds stale entries", failure.getClass().getSimpleName());
            } else {
                try { executor.schedule(() -> attempt(action, number + 1), delay.toMillis(), TimeUnit.MILLISECONDS); }
                catch (RuntimeException stopped) { pending.decrementAndGet(); exhausted.increment(); }
            }
        }
    }

    public int pending() { return pending.get(); }
    public long exhausted() { return exhausted.sum(); }
    @Override public void close() { executor.shutdownNow(); }
}
