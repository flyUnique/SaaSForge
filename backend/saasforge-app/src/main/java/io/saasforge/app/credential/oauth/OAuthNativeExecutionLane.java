package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Existing AsyncJob execution routing; no scheduler or independent durable queue. */
public final class OAuthNativeExecutionLane implements AsyncJobExecutionLane, AutoCloseable {
    private final ThreadPoolExecutor executor;
    private final Set<Long> admitted = ConcurrentHashMap.newKeySet();
    public OAuthNativeExecutionLane(int concurrency, int queueCapacity) {
        if (concurrency < 1 || concurrency > 64 || queueCapacity < 1 || queueCapacity > 4096) {
            throw new IllegalArgumentException("OAUTH_EXECUTION_CAPACITY_INVALID");
        }
        executor = new ThreadPoolExecutor(concurrency, concurrency, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), Thread.ofPlatform().name("credential-oauth-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }
    @Override public boolean supports(AsyncJob job) { return OAuthNativeJobScheduler.JOB_TYPE.equals(job.jobType()); }
    @Override public boolean tryExecute(AsyncJob job, Runnable command) {
        if (!supports(job) || !admitted.add(job.jobId())) return false;
        try {
            executor.execute(() -> {
                try { command.run(); }
                finally { admitted.remove(job.jobId()); }
            });
            return true;
        } catch (RejectedExecutionException rejected) {
            admitted.remove(job.jobId());
            return false;
        }
    }
    @Override public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException interrupted) {
            executor.shutdownNow(); Thread.currentThread().interrupt();
        }
    }
}
