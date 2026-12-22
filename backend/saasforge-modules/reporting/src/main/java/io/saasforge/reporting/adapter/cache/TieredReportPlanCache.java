package io.saasforge.reporting.adapter.cache;

import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportPlanCacheStats;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;

import java.util.Objects;
import java.util.Optional;

public final class TieredReportPlanCache implements ReportPlanCache {

    private final ReportPlanCache l1;
    private final ReportPlanCache l2;

    public TieredReportPlanCache(ReportPlanCache l1, ReportPlanCache l2) {
        this.l1 = Objects.requireNonNull(l1, "l1");
        this.l2 = Objects.requireNonNull(l2, "l2");
    }

    @Override
    public Optional<CompiledReportPlan> get(ReportPlanCacheKey key) {
        Optional<CompiledReportPlan> local = l1.get(key);
        if (local.isPresent()) {
            return local;
        }
        Optional<CompiledReportPlan> shared = l2.get(key);
        shared.ifPresent(plan -> l1.put(key, plan));
        return shared;
    }

    @Override
    public void put(ReportPlanCacheKey key, CompiledReportPlan plan) {
        l1.put(key, plan);
        l2.put(key, plan);
    }

    @Override
    public void invalidate(Long appId, Long reportVersionId) {
        l1.invalidate(appId, reportVersionId);
        l2.invalidate(appId, reportVersionId);
    }

    @Override
    public void invalidateAll(Long appId) {
        l1.invalidateAll(appId);
        l2.invalidateAll(appId);
    }

    @Override
    public ReportPlanCacheStats stats() {
        return l1.stats().plus(l2.stats());
    }
}
