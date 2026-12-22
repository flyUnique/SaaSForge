package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.export.ReportExportFormat;

import java.time.Duration;
import java.util.Objects;

public interface ReportExportAsyncJobPort {
    Submission submit(SubmitRequest request);
    record SubmitRequest(Long exportId, Long snapshotId, Long sourceAppId, String sourceAppCode, Long tenantId,
                         Long principalId, ReportExportFormat format, String idempotencyKey, int maxAttempts, Duration timeout) {
        public SubmitRequest { Objects.requireNonNull(format, "format"); }
    }
    record Submission(Long asyncJobId, Long exportId, boolean created) {
        public Submission {
            if (asyncJobId == null || asyncJobId <= 0) {
                throw new IllegalArgumentException("asyncJobId is required");
            }
            if (exportId == null || exportId <= 0) {
                throw new IllegalArgumentException("exportId is required");
            }
        }
    }
}
