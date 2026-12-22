package io.saasforge.reporting.application.quota;

import java.time.Instant;

public interface ReportRuntimeQuotaProbe {

    long countActiveExecutions(Long sourceAppId, Long tenantId);

    long countActiveExports(Long sourceAppId, Long tenantId);

    long countExecutionSubmissionsSince(Long sourceAppId, Long tenantId, Instant since);

    long countExportSubmissionsSince(Long sourceAppId, Long tenantId, Instant since);

    static ReportRuntimeQuotaProbe noop() {
        return new ReportRuntimeQuotaProbe() {
            @Override
            public long countActiveExecutions(Long sourceAppId, Long tenantId) {
                return 0;
            }

            @Override
            public long countActiveExports(Long sourceAppId, Long tenantId) {
                return 0;
            }

            @Override
            public long countExecutionSubmissionsSince(Long sourceAppId, Long tenantId, Instant since) {
                return 0;
            }

            @Override
            public long countExportSubmissionsSince(Long sourceAppId, Long tenantId, Instant since) {
                return 0;
            }
        };
    }
}
