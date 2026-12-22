package io.saasforge.reporting.adapter.cache.redisson;

import io.saasforge.reporting.adapter.cache.ReportPlanCacheCodec;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportPlanCacheStats;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class RedissonReportPlanCache implements ReportPlanCache {

    private static final String KEY_PREFIX = "reporting:plan:";

    private final RedissonClient redisson;
    private final ReportPlanCacheCodec codec;
    private final ReportingMetrics metrics;
    private final Duration ttl;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong puts = new AtomicLong();
    private final AtomicLong invalidations = new AtomicLong();
    private final AtomicLong degraded = new AtomicLong();

    public RedissonReportPlanCache(
            RedissonClient redisson,
            ReportPlanCacheCodec codec,
            ReportingProperties properties,
            ReportingMetrics metrics
    ) {
        this.redisson = Objects.requireNonNull(redisson, "redisson");
        this.codec = Objects.requireNonNull(codec, "codec");
        ReportingProperties requiredProperties = Objects.requireNonNull(properties, "properties");
        requiredProperties.validate();
        this.ttl = requiredProperties.getCache().getDistributedTtl();
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public Optional<CompiledReportPlan> get(ReportPlanCacheKey cacheKey) {
        try {
            RBucket<String> bucket = redisson.getBucket(key(cacheKey));
            String encoded = bucket.get();
            if (encoded == null) {
                misses.incrementAndGet();
                metric(ReportingMetrics.CacheOutcome.MISS);
                return Optional.empty();
            }
            Optional<CompiledReportPlan> decoded = codec.decode(encoded, cacheKey.compiledPlanDigest());
            if (decoded.isEmpty()) {
                degraded();
                return Optional.empty();
            }
            hits.incrementAndGet();
            metric(ReportingMetrics.CacheOutcome.HIT);
            return decoded;
        } catch (RuntimeException exception) {
            degraded();
            return Optional.empty();
        }
    }

    @Override
    public void put(ReportPlanCacheKey cacheKey, CompiledReportPlan plan) {
        try {
            redisson.<String>getBucket(key(cacheKey))
                    .set(codec.encode(Objects.requireNonNull(plan, "plan")), ttl.toMillis(), TimeUnit.MILLISECONDS);
            puts.incrementAndGet();
        } catch (RuntimeException exception) {
            degraded();
        }
    }

    @Override
    public void invalidate(Long appId, Long reportVersionId) {
        try {
            redisson.getKeys().deleteByPattern(KEY_PREFIX + requiredAppId(appId) + ":"
                    + requiredId(reportVersionId) + ":*");
            invalidations.incrementAndGet();
        } catch (RuntimeException exception) {
            degraded();
        }
    }

    @Override
    public void invalidateAll(Long appId) {
        try {
            redisson.getKeys().deleteByPattern(KEY_PREFIX + requiredAppId(appId) + ":*");
            invalidations.incrementAndGet();
        } catch (RuntimeException exception) {
            degraded();
        }
    }

    @Override
    public ReportPlanCacheStats stats() {
        return new ReportPlanCacheStats(hits.get(), misses.get(), puts.get(),
                invalidations.get(), degraded.get(), 0);
    }

    private void degraded() {
        degraded.incrementAndGet();
        metric(ReportingMetrics.CacheOutcome.DEGRADED);
    }

    private void metric(ReportingMetrics.CacheOutcome outcome) {
        try {
            metrics.cache(outcome);
        } catch (RuntimeException ignored) {
            // Cache observability must not affect report execution.
        }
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
