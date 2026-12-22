package io.saasforge.reporting.adapter.cache.caffeine;

import tools.jackson.databind.node.JsonNodeFactory;
import com.github.benmanes.caffeine.cache.Cache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CaffeineReportPlanCacheTest {

    private final ReportingMetrics metrics = mock(ReportingMetrics.class);
    private final CompiledReportPlan plan = plan("digest-a");

    @Test
    void cacheIdentityIncludesAppVersionAndCompiledDigestAndHitsReturnSameInstance() {
        @SuppressWarnings("unchecked")
        Cache<String, CompiledReportPlan> delegate = mock(Cache.class);
        CaffeineReportPlanCache cache = new CaffeineReportPlanCache(delegate, metrics);
        when(delegate.getIfPresent("reporting:plan:1:101:digest-a")).thenReturn(plan);

        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "digest-a"))).containsSame(plan);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(delegate).getIfPresent(key.capture());
        assertThat(key.getValue()).isEqualTo("reporting:plan:1:101:digest-a");
        verify(metrics).cache(ReportingMetrics.CacheOutcome.HIT);
    }

    @Test
    void missPutAndVersionInvalidationDoNotCrossDigestOrVersionBoundaries() {
        ReportingProperties properties = new ReportingProperties();
        properties.getCache().setMaximumPlans(2);
        CaffeineReportPlanCache cache = new CaffeineReportPlanCache(properties, metrics);
        CompiledReportPlan other = plan("digest-b");

        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "digest-a"))).isEmpty();
        cache.put(new ReportPlanCacheKey(1L, 101L, "digest-a"), plan);
        cache.put(new ReportPlanCacheKey(2L, 101L, "digest-a"), other);
        cache.put(new ReportPlanCacheKey(1L, 102L, "digest-b"), other);
        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "digest-a"))).containsSame(plan);
        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "digest-b"))).isEmpty();

        cache.invalidate(1L, 101L);

        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "digest-a"))).isEmpty();
        assertThat(cache.get(new ReportPlanCacheKey(2L, 101L, "digest-a"))).containsSame(other);
        assertThat(cache.get(new ReportPlanCacheKey(1L, 102L, "digest-b"))).containsSame(other);
    }

    @Test
    void delegateFailureDegradesToMissAndRecordsDegradedMetric() {
        @SuppressWarnings("unchecked")
        Cache<String, CompiledReportPlan> delegate = mock(Cache.class);
        CaffeineReportPlanCache cache = new CaffeineReportPlanCache(delegate, metrics);
        when(delegate.getIfPresent("reporting:plan:1:101:digest-a"))
                .thenThrow(new IllegalStateException("cache unavailable"));

        assertThat(cache.get(new ReportPlanCacheKey(1L, 101L, "digest-a"))).isEmpty();
        verify(metrics).cache(ReportingMetrics.CacheOutcome.DEGRADED);
    }

    private static CompiledReportPlan plan(String digest) {
        return new CompiledReportPlan("report-compiler-v1", 1,
                JsonNodeFactory.instance.objectNode(), Map.of(), List.of(), List.of(),
                "definition-digest", digest);
    }
}
