package io.saasforge.reporting.adapter.cache;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportPlanCacheStats;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class TieredReportPlanCacheTest {

    private static final ReportPlanCacheKey KEY = new ReportPlanCacheKey(1L, 101L, "digest-a");

    @Test
    void l2HitBackfillsL1() {
        RecordingCache l1 = new RecordingCache(Optional.empty());
        CompiledReportPlan plan = plan();
        RecordingCache l2 = new RecordingCache(Optional.of(plan));

        assertThat(new TieredReportPlanCache(l1, l2).get(KEY)).containsSame(plan);

        assertThat(l1.puts()).isEqualTo(1);
        assertThat(l2.gets()).isEqualTo(1);
    }

    @Test
    void invalidationIsSentToBothLevels() {
        RecordingCache l1 = new RecordingCache(Optional.empty());
        RecordingCache l2 = new RecordingCache(Optional.empty());

        new TieredReportPlanCache(l1, l2).invalidate(1L, 101L);

        assertThat(l1.invalidations()).isEqualTo(1);
        assertThat(l2.invalidations()).isEqualTo(1);
    }

    private static CompiledReportPlan plan() {
        return new CompiledReportPlan("report-compiler-v1", 1,
                JsonNodeFactory.instance.objectNode(), Map.of(), List.of(), List.of(),
                "definition-digest", "digest-a");
    }

    private static final class RecordingCache implements ReportPlanCache {
        private final Optional<CompiledReportPlan> hit;
        private final AtomicInteger gets = new AtomicInteger();
        private final AtomicInteger puts = new AtomicInteger();
        private final AtomicInteger invalidations = new AtomicInteger();

        private RecordingCache(Optional<CompiledReportPlan> hit) {
            this.hit = hit;
        }

        @Override
        public Optional<CompiledReportPlan> get(ReportPlanCacheKey key) {
            gets.incrementAndGet();
            return hit;
        }

        @Override
        public void put(ReportPlanCacheKey key, CompiledReportPlan plan) {
            puts.incrementAndGet();
        }

        @Override
        public void invalidate(Long appId, Long reportVersionId) {
            invalidations.incrementAndGet();
        }

        @Override
        public void invalidateAll(Long appId) {
        }

        @Override
        public ReportPlanCacheStats stats() {
            return ReportPlanCacheStats.empty();
        }

        int gets() { return gets.get(); }
        int puts() { return puts.get(); }
        int invalidations() { return invalidations.get(); }
    }
}
