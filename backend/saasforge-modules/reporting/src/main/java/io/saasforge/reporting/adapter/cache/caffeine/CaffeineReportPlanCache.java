package io.saasforge.reporting.adapter.cache.caffeine;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportPlanCacheStats;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

public final class CaffeineReportPlanCache implements ReportPlanCache {

    private static final String KEY_PREFIX = "reporting:plan:";

    private final Cache<String, CompiledReportPlan> cache;
    private final ReportingMetrics metrics;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong puts = new AtomicLong();
    private final AtomicLong invalidations = new AtomicLong();
    private final AtomicLong degraded = new AtomicLong();

    public CaffeineReportPlanCache(ReportingProperties properties, ReportingMetrics metrics) {
        this(newCache(properties), metrics);
    }

    CaffeineReportPlanCache(Cache<String, CompiledReportPlan> cache, ReportingMetrics metrics) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public Optional<CompiledReportPlan> get(ReportPlanCacheKey cacheKey) {
        String key = key(cacheKey);
        try {
            CompiledReportPlan plan = cache.getIfPresent(key);
            if (plan == null) {
                misses.incrementAndGet();
                metric(ReportingMetrics.CacheOutcome.MISS);
            } else {
                hits.incrementAndGet();
                metric(ReportingMetrics.CacheOutcome.HIT);
            }
            return Optional.ofNullable(plan);
        } catch (RuntimeException exception) {
            degraded();
            return Optional.empty();
        }
    }

    @Override
    public void put(ReportPlanCacheKey cacheKey, CompiledReportPlan plan) {
        try {
            cache.put(key(cacheKey), Objects.requireNonNull(plan, "plan"));
            puts.incrementAndGet();
        } catch (RuntimeException exception) {
            degraded();
        }
    }

    @Override
    public void invalidate(Long appId, Long reportVersionId) {
        String prefix = KEY_PREFIX + requiredAppId(appId) + ":" + requiredId(reportVersionId) + ":";
        try {
            cache.asMap().keySet().removeIf(key -> key.startsWith(prefix));
            invalidations.incrementAndGet();
        } catch (RuntimeException exception) {
            degraded();
        }
    }

    @Override
    public void invalidateAll(Long appId) {
        String prefix = KEY_PREFIX + requiredAppId(appId) + ":";
        try {
            cache.asMap().keySet().removeIf(key -> key.startsWith(prefix));
            invalidations.incrementAndGet();
        } catch (RuntimeException exception) {
            degraded();
        }
    }

    @Override
    public ReportPlanCacheStats stats() {
        return new ReportPlanCacheStats(
                hits.get(),
                misses.get(),
                puts.get(),
                invalidations.get(),
                degraded.get(),
                cache.estimatedSize());
    }

    private void metric(ReportingMetrics.CacheOutcome outcome) {
        try {
            metrics.cache(outcome);
        } catch (RuntimeException ignored) {
            // Cache observability must not affect report execution.
        }
    }

    private void degraded() {
        degraded.incrementAndGet();
        metric(ReportingMetrics.CacheOutcome.DEGRADED);
    }

    private static Cache<String, CompiledReportPlan> newCache(ReportingProperties properties) {
        ReportingProperties source = Objects.requireNonNull(properties, "properties");
        source.validate();
        return Caffeine.newBuilder()
                .maximumSize(source.getCache().getMaximumPlans())
                .expireAfterAccess(source.getCache().getExpireAfterAccess())
                .build();
    }

    private static String key(ReportPlanCacheKey cacheKey) {
        ReportPlanCacheKey required = Objects.requireNonNull(cacheKey, "cacheKey");
        return KEY_PREFIX + requiredAppId(required.appId()) + ":"
                + requiredId(required.reportVersionId()) + ":" + required.compiledPlanDigest();
    }

    private static long requiredAppId(Long value) {
        if (value == null || value < 0) {
            throw new IllegalArgumentException("appId is required");
        }
        return value;
    }

    private static long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException("reportVersionId is required");
        }
        return value;
    }
}
