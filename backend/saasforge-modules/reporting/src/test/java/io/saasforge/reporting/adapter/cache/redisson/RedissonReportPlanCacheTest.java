package io.saasforge.reporting.adapter.cache.redisson;

import io.saasforge.reporting.adapter.cache.ReportPlanCacheCodec;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.redisson.api.RKeys;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedissonReportPlanCacheTest {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportDigestService digests = new ReportDigestService();
    private final ReportPlanCacheCodec codec = new ReportPlanCacheCodec(canonicalJson, digests);
    private final ReportingMetrics metrics = mock(ReportingMetrics.class);
    private final RedissonClient redisson = mock(RedissonClient.class);
    private final ReportingProperties properties = new ReportingProperties();

    @Test
    void usesAppVersionDigestKeyAndConfiguredTtlForPutAndGet() {
        properties.getCache().setDistributedTtl(Duration.ofSeconds(2));
        @SuppressWarnings("unchecked")
        RBucket<String> bucket = mock(RBucket.class);
        CompiledReportPlan plan = plan();
        String key = "reporting:plan:1:101:" + plan.compiledPlanDigest();
        when(redisson.<String>getBucket(key)).thenReturn(bucket);
        when(bucket.get()).thenReturn(codec.encode(plan));
        RedissonReportPlanCache cache = cache();

        cache.put(new ReportPlanCacheKey(1L, 101L, plan.compiledPlanDigest()), plan);

        verify(bucket).set(anyString(), eq(2_000L), eq(TimeUnit.MILLISECONDS));
        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, plan.compiledPlanDigest()))).contains(plan);
        assertThat(cache.stats().hits()).isEqualTo(1);
        verify(metrics).cache(ReportingMetrics.CacheOutcome.HIT);
    }

    @Test
    void invalidatesVersionAndAppWideKeysByPattern() {
        RKeys keys = mock(RKeys.class);
        when(redisson.getKeys()).thenReturn(keys);
        RedissonReportPlanCache cache = cache();

        cache.invalidate(1L, 101L);
        cache.invalidateAll(1L);

        verify(keys).deleteByPattern("reporting:plan:1:101:*");
        verify(keys).deleteByPattern("reporting:plan:1:*");
        assertThat(cache.stats().invalidations()).isEqualTo(2);
    }

    @Test
    void digestMismatchAndRedisFailureDegradeToMiss() {
        @SuppressWarnings("unchecked")
        RBucket<String> bucket = mock(RBucket.class);
        CompiledReportPlan plan = plan();
        String key = "reporting:plan:1:101:" + plan.compiledPlanDigest();
        when(redisson.<String>getBucket(key)).thenReturn(bucket);
        when(bucket.get()).thenReturn(codec.encode(plan)).thenThrow(new IllegalStateException("redis down"));
        RedissonReportPlanCache cache = cache();

        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "0".repeat(64)))).isEmpty();
        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, plan.compiledPlanDigest()))).contains(plan);
        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, plan.compiledPlanDigest()))).isEmpty();

        assertThat(cache.stats().degraded()).isEqualTo(2);
        verify(metrics, times(2)).cache(ReportingMetrics.CacheOutcome.DEGRADED);
    }

    private RedissonReportPlanCache cache() {
        return new RedissonReportPlanCache(redisson, codec, properties, metrics);
    }

    private CompiledReportPlan plan() {
        ReportDefinitionPayload definition = new ReportDefinitionPayload(
                1,
                "Sales",
                List.of(),
                List.of(),
                new ReportWorkbook(List.of()),
                List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"),
                Locale.US
        );
        Map<String, Object> provisional = new LinkedHashMap<>();
        provisional.put("compilerVersion", "report-compiler-v1");
        provisional.put("schemaVersion", 1);
        provisional.put("canonicalDefinition", canonicalJson.tree(definition));
        provisional.put("definitionContentDigest", "definition-digest");
        provisional.put("nodes", Map.of());
        provisional.put("layers", List.of());
        provisional.put("dependencies", List.of());
        String digest = digests.compiledPlanDigest(canonicalJson.write(provisional));
        return new CompiledReportPlan("report-compiler-v1", 1,
                canonicalJson.tree(definition), Map.of(), List.of(), List.of(),
                "definition-digest", digest);
    }
}
