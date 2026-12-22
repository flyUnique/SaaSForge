package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiCacheException;
import io.saasforge.bi.application.port.BiCacheLookupResult;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiQueryCacheKey;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public final class BiDatasetRuntime implements BiDatasetLoader {

    private final BiDatasetQueryPort queryPort;
    private final BiQueryCache cache;
    private final BiMetrics metrics;
    private final Clock clock;

    public BiDatasetRuntime(
            BiDatasetQueryPort queryPort,
            BiQueryCache cache,
            BiMetrics metrics
    ) {
        this(queryPort, cache, metrics, Clock.systemUTC());
    }

    public BiDatasetRuntime(
            BiDatasetQueryPort queryPort,
            BiQueryCache cache,
            BiMetrics metrics,
            Clock clock
    ) {
        this.queryPort = Objects.requireNonNull(queryPort, "queryPort");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public BiDatasetLoadResult load(
            SecurityContext context,
            BiDatasetPlan plan,
            boolean forceRefresh
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(plan, "plan");
        BiDatasetExecutionStamp stamp = plan.bindingId() == null
                ? queryPort.resolveExecutionStamp(
                        context, plan.datasetVersion().exchangeQueryVersionId())
                : queryPort.resolveReleaseExecutionStamp(
                        context, plan.bindingId(),
                        plan.datasetVersion().exchangeQueryVersionId(),
                        plan.validationOnly());
        // A smaller result contract must never read or populate the complete Dataset cache.
        // The controlled query probes maximumRows + 1 and rejects overflow, rather than truncating.
        if (plan.maximumRows() < plan.datasetVersion().maxRows()) {
            Instant startedAt = clock.instant();
            metrics.recordCache(BiMetrics.CacheOutcome.SKIP);
            try {
                BiDatasetQueryResult result = execute(context, plan, stamp);
                metrics.recordDatasetQuery(outcome(result), elapsed(startedAt));
                return BiDatasetLoadResult.live(result, stamp);
            } catch (RuntimeException exception) {
                metrics.recordDatasetQuery(BiMetrics.QueryOutcome.ERROR, elapsed(startedAt));
                throw exception;
            }
        }
        BiQueryCacheKey key = BiQueryCacheKey.of(context, plan, stamp);
        Instant startedAt = clock.instant();
        try {
            BiCacheLookupResult cached = cache.getOrLoad(
                    key, forceRefresh, () -> execute(context, plan, stamp));
            metrics.recordCache(cacheOutcome(cached));
            metrics.recordDatasetQuery(outcome(cached.result()), elapsed(startedAt));
            return BiDatasetLoadResult.from(cached, stamp);
        } catch (BiCacheException exception) {
            metrics.recordCacheDegraded();
            try {
                BiDatasetQueryResult result = execute(context, plan, stamp);
                metrics.recordDatasetQuery(outcome(result), elapsed(startedAt));
                return BiDatasetLoadResult.live(result, stamp);
            } catch (RuntimeException failure) {
                metrics.recordDatasetQuery(BiMetrics.QueryOutcome.ERROR, elapsed(startedAt));
                throw failure;
            }
        } catch (RuntimeException exception) {
            metrics.recordCache(BiMetrics.CacheOutcome.MISS);
            metrics.recordDatasetQuery(BiMetrics.QueryOutcome.ERROR, elapsed(startedAt));
            throw exception;
        }
    }

    private BiDatasetQueryResult execute(
            SecurityContext context,
            BiDatasetPlan plan,
            BiDatasetExecutionStamp stamp
    ) {
        return queryPort.execute(
                context,
                new BiDatasetQueryRequest(
                        plan.datasetVersion().versionId(),
                        plan.datasetVersion().exchangeQueryVersionId(),
                        plan.bindingId(),
                        plan.parameters(),
                        plan.maximumRows(),
                        plan.datasetVersion().queryTimeoutSeconds(),
                        plan.validationOnly()),
                stamp);
    }

    private static BiMetrics.QueryOutcome outcome(BiDatasetQueryResult result) {
        return result.rows().isEmpty()
                ? BiMetrics.QueryOutcome.EMPTY : BiMetrics.QueryOutcome.SUCCESS;
    }

    private static BiMetrics.CacheOutcome cacheOutcome(BiCacheLookupResult result) {
        if (result.cacheHit()) {
            return BiMetrics.CacheOutcome.HIT;
        }
        if (result.cacheSkipped()) {
            return BiMetrics.CacheOutcome.SKIP;
        }
        return BiMetrics.CacheOutcome.MISS;
    }

    private Duration elapsed(Instant startedAt) {
        return Duration.between(startedAt, clock.instant());
    }
}
