package io.saasforge.cache.application;

import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CachePolicyRefreshService {
    private static final Logger LOG = LoggerFactory.getLogger(CachePolicyRefreshService.class);
    private final io.saasforge.cache.port.CacheMetrics metrics;
    private final CachePolicySnapshotLoader loader;
    private final AtomicCachePolicySnapshotStore store;
    public CachePolicyRefreshService(CachePolicySnapshotLoader loader, AtomicCachePolicySnapshotStore store) { this(loader, store, io.saasforge.cache.port.CacheMetrics.noop()); }
    public CachePolicyRefreshService(CachePolicySnapshotLoader loader, AtomicCachePolicySnapshotStore store, io.saasforge.cache.port.CacheMetrics metrics) { this.loader = loader; this.store = store; this.metrics = metrics; }
    public synchronized CacheRefreshResult refresh() {
        long start = System.nanoTime();
        try {
            var snapshot = loader.load(store.snapshot()); store.install(snapshot); record("success", start);
            return new CacheRefreshResult(true, snapshot.revisions(), snapshot.verifiedAt(), null);
        } catch (RuntimeException failure) {
            boolean rollback = failure instanceof CachePolicySnapshotLoader.RevisionRollbackException;
            String code = rollback ? "REVISION_ROLLBACK" : "REFRESH_FAILED";
            store.fail(code, rollback); record(code, start);
            LOG.warn("Cache policy refresh failed: {} ({})", code, failure.getClass().getSimpleName());
            return new CacheRefreshResult(false, store.snapshot().revisions(), store.snapshot().verifiedAt(), code);
        }
    }
    /** Non-blocking observation for responses after a policy transaction has committed. */
    public CacheRefreshResult currentResult() {
        var state = store.state();
        var snapshot = state.snapshot();
        return new CacheRefreshResult(snapshot.initialized() && !state.unsafe() && state.failureCode() == null,
                snapshot.revisions(), snapshot.verifiedAt(), state.failureCode());
    }
    private void record(String outcome, long start) {
        try { metrics.record("_configuration", io.saasforge.cache.core.CacheMode.OFF, "refresh", outcome, System.nanoTime() - start); }
        catch (RuntimeException ignored) { /* Observation only. */ }
    }
}
