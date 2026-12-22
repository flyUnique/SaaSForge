package io.saasforge.file.adapter.storage;

import okhttp3.Dns;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded caller wait and concurrency, even if the JVM resolver ignores interruption. */
public final class BoundedStorageDns implements Dns, AutoCloseable {
    private final Dns resolver;
    private final Duration timeout;
    private final Semaphore slots = new Semaphore(8);
    private final ExecutorService executor;

    public BoundedStorageDns() {
        this(Dns.SYSTEM, Duration.ofSeconds(2));
    }

    public BoundedStorageDns(Dns resolver, Duration timeout) {
        this(resolver, timeout, Executors.newVirtualThreadPerTaskExecutor());
    }

    BoundedStorageDns(Dns resolver, Duration timeout, ExecutorService executor) {
        this.resolver = Objects.requireNonNull(resolver);
        this.timeout = Objects.requireNonNull(timeout);
        this.executor = Objects.requireNonNull(executor);
        if (timeout.isNegative() || timeout.isZero())
            throw new IllegalArgumentException("positive DNS timeout required");
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        return lookup(hostname, timeout);
    }

    /** Caps a single caller's wait without changing the resolver's shared concurrency bound. */
    public List<InetAddress> lookup(String hostname, Duration remaining) throws UnknownHostException {
        long wait = Math.min(timeout.toNanos(), remaining.toNanos());
        if (wait <= 0 || executor.isShutdown() || !slots.tryAcquire()) throw unavailable();
        var claimed = new AtomicBoolean();
        var future = new FutureTask<>(() -> {
            if (!claimed.compareAndSet(false, true)) throw unavailable();
            try {
                return resolver.lookup(hostname);
            } finally {
                slots.release();
            }
        });
        try {
            executor.execute(future);
            return future.get(wait, TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException | TimeoutException | RejectedExecutionException failed) {
            throw unavailable();
        } finally {
            future.cancel(true);
            // A queued cancellation may prevent the Callable from ever entering its finally block.
            // Once the delegate owns the slot, only its actual return releases it.
            if (claimed.compareAndSet(false, true)) slots.release();
        }
    }

    private static UnknownHostException unavailable() {
        return new UnknownHostException("storage DNS unavailable");
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
