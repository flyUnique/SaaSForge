package io.saasforge.cache.adapter.metrics;

import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.port.CacheMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;

public final class MicrometerCacheMetrics implements CacheMetrics {
    private final MeterRegistry registry;
    public MicrometerCacheMetrics(MeterRegistry registry) { this.registry = registry; }
    @Override public void record(String scene, CacheMode mode, String operation, String result, long nanos) {
        registry.counter("saasforge.cache.operations", "scene", scene, "mode", mode.name(), "operation", operation, "result", result).increment();
        registry.timer("saasforge.cache.duration", "scene", scene, "mode", mode.name(), "operation", operation, "result", result).record(nanos, TimeUnit.NANOSECONDS);
    }
}
