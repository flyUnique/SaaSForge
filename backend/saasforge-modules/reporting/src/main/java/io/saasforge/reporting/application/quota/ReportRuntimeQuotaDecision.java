package io.saasforge.reporting.application.quota;

public record ReportRuntimeQuotaDecision(boolean allowed, ReportRuntimeOperation operation,
                                         ReportRuntimeQuotaScope scope, String reasonCode,
                                         long limit, long current) {

    public ReportRuntimeQuotaDecision {
        if (operation == null) {
            throw new IllegalArgumentException("operation is required");
        }
        if (scope == null) {
            throw new IllegalArgumentException("scope is required");
        }
        if (!allowed && (reasonCode == null || reasonCode.isBlank())) {
            throw new IllegalArgumentException("reasonCode is required for rejected quota decisions");
        }
        if (limit < 0 || current < 0) {
            throw new IllegalArgumentException("quota values must not be negative");
        }
    }

    public static ReportRuntimeQuotaDecision allow(ReportRuntimeOperation operation,
                                                   ReportRuntimeQuotaScope scope,
                                                   long limit,
                                                   long current) {
        return new ReportRuntimeQuotaDecision(true, operation, scope, null, limit, current);
    }

    public static ReportRuntimeQuotaDecision reject(ReportRuntimeOperation operation,
                                                    ReportRuntimeQuotaScope scope,
                                                    String reasonCode,
                                                    long limit,
                                                    long current) {
        return new ReportRuntimeQuotaDecision(false, operation, scope, reasonCode, limit, current);
    }
}
