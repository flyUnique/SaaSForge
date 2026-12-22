package io.saasforge.reporting.application.port;

public record ReportPlanCacheStats(long hits, long misses, long puts, long invalidations,
                                   long degraded, long estimatedSize) {

    public ReportPlanCacheStats {
        if (hits < 0 || misses < 0 || puts < 0 || invalidations < 0 || degraded < 0 || estimatedSize < 0) {
            throw new IllegalArgumentException("cache stats must not be negative");
        }
    }

    public static ReportPlanCacheStats empty() {
        return new ReportPlanCacheStats(0, 0, 0, 0, 0, 0);
    }

    public ReportPlanCacheStats plus(ReportPlanCacheStats other) {
        return new ReportPlanCacheStats(
                hits + other.hits,
                misses + other.misses,
                puts + other.puts,
                invalidations + other.invalidations,
                degraded + other.degraded,
                estimatedSize + other.estimatedSize);
    }

    public double hitRate() {
        long reads = hits + misses;
        return reads == 0 ? 0.0d : (double) hits / reads;
    }
}
