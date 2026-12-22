package io.saasforge.reporting.application.port;

public record ReportPlanCacheKey(Long appId, Long reportVersionId, String compiledPlanDigest) {

    public ReportPlanCacheKey {
        if (appId == null || appId <= 0) {
            throw new IllegalArgumentException("appId is required");
        }
        if (reportVersionId == null || reportVersionId <= 0) {
            throw new IllegalArgumentException("reportVersionId is required");
        }
        if (compiledPlanDigest == null || compiledPlanDigest.isBlank()) {
            throw new IllegalArgumentException("compiledPlanDigest is required");
        }
    }
}
