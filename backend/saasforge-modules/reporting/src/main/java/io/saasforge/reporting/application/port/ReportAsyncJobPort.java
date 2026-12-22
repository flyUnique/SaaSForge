package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.execution.ReportTriggerType;

import java.time.Duration;
import java.util.Objects;

public interface ReportAsyncJobPort {

    Submission submit(SubmitRequest request);

    void cancel(Long tenantId, Long sourceAppId, Long asyncJobId);

    record SubmitRequest(Long executionId, Long sourceAppId, String sourceAppCode, Long tenantId,
                         Long principalId, Long reportVersionId, String idempotencyKey,
                         ReportTriggerType triggerType, int maxAttempts, Duration timeout) {
        public SubmitRequest {
            requireId(executionId, "executionId");
            requireId(sourceAppId, "sourceAppId");
            requireText(sourceAppCode, "sourceAppCode");
            requireId(tenantId, "tenantId");
            requireId(principalId, "principalId");
            requireId(reportVersionId, "reportVersionId");
            requireText(idempotencyKey, "idempotencyKey");
            Objects.requireNonNull(triggerType, "triggerType");
            if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be positive");
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
        }
    }

    record Submission(Long asyncJobId, Long executionId) {
        public Submission {
            requireId(asyncJobId, "asyncJobId");
            requireId(executionId, "executionId");
        }
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
    }
}
