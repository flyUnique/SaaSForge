package io.saasforge.cache.core;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Permits are released only when the source exits, even if a source ignores interruption. */
public final class CacheLoadCoordinator implements AutoCloseable {
    private final ConcurrentHashMap<String, Flight> flights = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore permits;
    private final Duration timeout;
    private final int maximumLoads;
    private final java.util.concurrent.atomic.LongAdder coalesced = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder rejected = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder timedOut = new java.util.concurrent.atomic.LongAdder();
    private final AtomicBoolean closed = new AtomicBoolean();
    private record Flight(CompletableFuture<Object> future, AtomicBoolean active, long deadline) { }
    public CacheLoadCoordinator(int maximumLoads, Duration timeout) {
        if (maximumLoads < 1 || timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("Invalid load limits");
        this.maximumLoads = maximumLoads; permits = new Semaphore(maximumLoads); this.timeout = timeout;
    }
    public long coalescedCount() { return coalesced.sum(); }
    public long rejectedCount() { return rejected.sum(); }
    public long timedOutCount() { return timedOut.sum(); }
    public int activeLoads() { return maximumLoads - permits.availablePermits(); }
    public Duration timeout() { return timeout; }
    @SuppressWarnings("unchecked")
    public <T> T load(String key, Function<BooleanSupplier, T> loader) {
        if (closed.get()) throw new IllegalStateException("Cache loader closed");
        Flight candidate = new Flight(new CompletableFuture<>(), new AtomicBoolean(true), System.nanoTime() + timeout.toNanos());
        Flight previous = flights.putIfAbsent(key, candidate);
        Flight flight = previous == null ? candidate : previous;
        if (previous != null) coalesced.increment();
        if (previous == null) {
            if (!permits.tryAcquire()) {
                rejected.increment();
                flights.remove(key, candidate);
                candidate.future().completeExceptionally(new IllegalStateException("Cache source concurrency limit reached"));
            } else {
                try {
                    executor.submit(() -> {
                        try { candidate.future().complete(loader.apply(() -> candidate.active().get() && System.nanoTime() < candidate.deadline())); }
                        catch (Throwable failure) { candidate.future().completeExceptionally(failure); }
                        finally { flights.remove(key, candidate); permits.release(); }
                    });
                } catch (RuntimeException failure) {
                    flights.remove(key, candidate); permits.release(); candidate.future().completeExceptionally(failure);
                }
            }
        }
        try { return (T) flight.future().get(Math.max(1, flight.deadline() - System.nanoTime()), TimeUnit.NANOSECONDS); }
        catch (TimeoutException ex) { timedOut.increment(); flight.active().set(false); throw new IllegalStateException("Cache source load timed out", ex); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException("Cache source load interrupted", ex); }
        catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            if (ex.getCause() instanceof Error error) throw error;
            throw new IllegalStateException("Cache source load failed", ex.getCause());
        }
    }
    @Override public void close() { closed.set(true); flights.values().forEach(f -> f.active().set(false)); executor.shutdownNow(); }
}
