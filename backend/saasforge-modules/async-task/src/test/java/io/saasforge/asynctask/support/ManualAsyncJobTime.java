package io.saasforge.asynctask.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Drives an external timer deterministically; no worker, claim or trigger behavior is simulated here. */
public final class ManualAsyncJobTime extends Clock {
    private Instant now = Instant.parse("2026-11-07T00:00:00Z");
    private final Timer timer = new Timer();
    public ScheduledExecutorService scheduler() { return timer; }
    public void advanceSeconds(long seconds) { now = now.plusSeconds(seconds); }
    public int pendingCount() { return (int) timer.tasks.stream().filter(task -> !task.isDone()).count(); }
    public List<Runnable> callbacks() { return timer.tasks.stream().map(task -> task.callback).toList(); }
    public void rejectSchedules() { timer.reject = true; }
    public void runDueTasks() {
        for (int count = 0; count < 100; count++) {
            var next = timer.tasks.stream().filter(task -> !task.isDone() && !task.at.isAfter(now))
                    .min(Comparator.comparing(task -> task.at));
            if (next.isEmpty()) return;
            next.orElseThrow().run();
        }
        throw new AssertionError("Timer failed to quiesce");
    }
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return now; }

    private final class Task<V> extends FutureTask<V> implements ScheduledFuture<V> {
        final Instant at;
        final Runnable callback;
        Task(Callable<V> action, Runnable callback, long delay, TimeUnit unit) {
            super(action); this.callback = callback; at = now.plusNanos(unit.toNanos(delay));
        }
        @Override public long getDelay(TimeUnit unit) { return unit.convert(Duration.between(now, at).toNanos(), TimeUnit.NANOSECONDS); }
        @Override public int compareTo(Delayed other) { return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS)); }
    }
    private final class Timer extends AbstractExecutorService implements ScheduledExecutorService {
        final List<Task<?>> tasks = new ArrayList<>();
        boolean stopped;
        boolean reject;
        @Override public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            if (stopped || reject) throw new RejectedExecutionException("Controlled timer rejection");
            var task = new Task<>(Executors.callable(command, null), command, delay, unit); tasks.add(task); return task;
        }
        @Override public <V> ScheduledFuture<V> schedule(Callable<V> command, long delay, TimeUnit unit) {
            if (stopped || reject) throw new RejectedExecutionException("Controlled timer rejection");
            var task = new Task<>(command, () -> { }, delay, unit); tasks.add(task); return task;
        }
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initial, long period, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initial, long delay, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() { stopped = true; tasks.forEach(task -> task.cancel(false)); }
        @Override public List<Runnable> shutdownNow() { shutdown(); return List.of(); }
        @Override public boolean isShutdown() { return stopped; }
        @Override public boolean isTerminated() { return stopped; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return stopped; }
    }
}
