package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.execution.ReportTriggerType;

import java.time.Duration;
import java.util.Objects;

public interface ReportExecutionDispatchPort {

    Submission submit(SubmitRequest request);

    void cancel(Long tenantId, Long sourceAppId, Long asyncJobId);

    record SubmitRequest(Long executionId, Long sourceAppId, String sourceAppCode,
                         Long tenantId, Long executionPrincipalId, Long reportVersionId,
                         String idempotencyKey, ReportTriggerType triggerType,
                         int maximumAttempts, Duration timeout) {
        public SubmitRequest {
            requireId(executionId, "executionId");
            requireId(sourceAppId, "sourceAppId");
            if (sourceAppCode == null || sourceAppCode.isBlank()) {
                throw new IllegalArgumentException("sourceAppCode is required");
            }
            requireId(tenantId, "tenantId");
            requireId(executionPrincipalId, "executionPrincipalId");
            requireId(reportVersionId, "reportVersionId");
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                throw new IllegalArgumentException("idempotencyKey is required");
            }
            triggerType = Objects.requireNonNull(triggerType, "triggerType");
            if (maximumAttempts <= 0) {
                throw new IllegalArgumentException("maximumAttempts must be positive");
            }
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
        }

        private static void requireId(Long value, String name) {
            if (value == null || value <= 0) {
                throw new IllegalArgumentException(name + " is required");
            }
        }
    }

    record Submission(Long asyncJobId, Long executionId) {
        public Submission {
            if (asyncJobId == null || asyncJobId <= 0) {
                throw new IllegalArgumentException("asyncJobId is required");
            }
            if (executionId == null || executionId <= 0) {
                throw new IllegalArgumentException("executionId is required");
            }
        }
    }
}
