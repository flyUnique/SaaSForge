package io.saasforge.asynctask.core;

import io.saasforge.security.ExecutionScope;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Resources owned by one synchronous worker attempt, including its final Job writeback. */
public final class AsyncJobExecutionResources {
    private static final ThreadLocal<AsyncJobExecutionResources> CURRENT = new ThreadLocal<>();
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AsyncJobExecutionResources.class);

    private final AsyncJob job;
    private final Map<String, AutoCloseable> resources = new LinkedHashMap<>();
    private boolean closed;

    private AsyncJobExecutionResources(AsyncJob job) {
        this.job = job;
    }

    static boolean execute(AsyncJob job, BooleanSupplier execution) {
        var previous = CURRENT.get();
        var owned = new AsyncJobExecutionResources(job);
        CURRENT.set(owned);
        try {
            return execution.getAsBoolean();
        } finally {
            try { owned.close(); }
            finally { restore(previous); }
        }
    }

    /** Carry the same attempt into a bounded operation that the worker waits for. */
    public static <T> Callable<T> carry(Callable<T> operation) {
        var captured = CURRENT.get();
        if (captured == null) return operation;
        return () -> {
            var previous = CURRENT.get();
            CURRENT.set(captured);
            try { return operation.call(); }
            finally { restore(previous); }
        };
    }

    private static void restore(AsyncJobExecutionResources previous) {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }

    private synchronized void close() {
        closed = true;
        for (var resource : resources.values().stream().toList().reversed()) {
            try { resource.close(); }
            catch (Exception failure) {
                LOG.warn("asyncJobResourceReleaseFailed jobId={} errorType={}",job.jobId(),failure.getClass().getSimpleName());
            }
        }
    }

    private synchronized boolean retain(String key, Supplier<AutoCloseable> acquire) {
        return !closed && resources.computeIfAbsent(key, ignored -> acquire.get()) != null;
    }

    public static boolean retainAppResource(Long tenantId, Long appId, Long jobId, int attempt,
            String key, Supplier<AutoCloseable> acquire) {
        var current = CURRENT.get();
        if (current == null || current.job.executionScope() != ExecutionScope.APP
                || !Objects.equals(current.job.tenantId(),tenantId) || !Objects.equals(current.job.sourceAppId(),appId)
                || !Objects.equals(current.job.jobId(),jobId) || current.job.attempts() != attempt) return false;
        return current.retain(key,acquire);
    }
}
