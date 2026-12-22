package io.saasforge.reporting.application.operations;

import io.saasforge.reporting.application.quota.ReportRuntimeOperation;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaScope;

public record ReportOperationsQuotaView(ReportRuntimeOperation operation, ReportRuntimeQuotaScope scope,
                                        long limit, long current, boolean allowed, String reasonCode) {
}
