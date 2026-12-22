package io.saasforge.asynctask.adapter.trigger;

import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;

/** Owns the private timer without exposing an executor bean to Spring's global scheduler discovery. */
public final class AsyncJobWakeupTimer implements AutoCloseable {
    private final ScheduledExecutorService executor;

    public AsyncJobWakeupTimer(ScheduledExecutorService executor) {
        this.executor = Objects.requireNonNull(executor);
    }

    public static AsyncJobWakeupTimer managed(ClassLoader applicationClassLoader) {
        var factory = Thread.ofPlatform().inheritInheritableThreadLocals(false)
                .name("saasforge-async-wakeup-", 0).factory();
        var executor = new ScheduledThreadPoolExecutor(1, command -> {
            var thread = factory.newThread(command);
            thread.setContextClassLoader(applicationClassLoader);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return new AsyncJobWakeupTimer(executor);
    }

    public ScheduledExecutorService executor() {
        return executor;
    }

    @Override
    public void close() {
        executor.shutdown();
    }
}
