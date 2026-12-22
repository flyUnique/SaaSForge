package io.saasforge.cache.port;

import io.saasforge.cache.core.CacheMode;

public interface CacheMetrics {
    void record(String scene, CacheMode mode, String operation, String result, long nanos);
    static CacheMetrics noop() { return (scene, mode, operation, result, nanos) -> { }; }
}
