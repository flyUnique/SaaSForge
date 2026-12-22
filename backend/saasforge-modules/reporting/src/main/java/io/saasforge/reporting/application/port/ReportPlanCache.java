package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.plan.CompiledReportPlan;

import java.util.Optional;

public interface ReportPlanCache {

    Optional<CompiledReportPlan> get(ReportPlanCacheKey key);

    void put(ReportPlanCacheKey key, CompiledReportPlan plan);

    void invalidate(Long appId, Long reportVersionId);

    void invalidateAll(Long appId);

    ReportPlanCacheStats stats();
}
