package io.saasforge.reporting.domain.execution;

import java.time.Instant;
import java.util.Objects;

public record ReportExecution(Long id, Long sourceAppId, Long tenantId, Long reportDefinitionId, Long reportVersionId,
                              Long requestedBy, Long executionPrincipalId, Long asyncJobId, String idempotencyKey,
                              ReportTriggerType triggerType, ReportParameterEnvelope parameterEnvelope, String parameterDigest,
                              String dataScopeDigest, String securityDigest, String compiledPlanDigest,
                              ReportExecutionStatus status, Instant submittedAt, Instant startedAt, Instant finishedAt,
                              String errorCode, String errorMessage, Long snapshotId, long versionNo, Long routeBindingId) {

    public ReportExecution {
        requireId(id, "id");
        requireBinding(routeBindingId);
        requireId(sourceAppId, "sourceAppId");
        requireId(tenantId, "tenantId");
        requireId(reportDefinitionId, "reportDefinitionId");
        requireId(reportVersionId, "reportVersionId");
        requireId(requestedBy, "requestedBy");
        requireId(executionPrincipalId, "executionPrincipalId");
        requireId(asyncJobId, "asyncJobId");
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new IllegalArgumentException("idempotencyKey is required");
        Objects.requireNonNull(triggerType, "triggerType");
        Objects.requireNonNull(parameterEnvelope, "parameterEnvelope");
        requireDigest(parameterDigest, "parameterDigest");
        requireDigest(dataScopeDigest, "dataScopeDigest");
        requireDigest(securityDigest, "securityDigest");
        requireDigest(compiledPlanDigest, "compiledPlanDigest");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(submittedAt, "submittedAt");
        if (startedAt != null && startedAt.isBefore(submittedAt)) throw new IllegalArgumentException("timestamps must be monotonic");
        if (finishedAt != null && startedAt != null && finishedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("timestamps must be monotonic");
        }
        if (errorCode != null && errorCode.isBlank()) throw new IllegalArgumentException("errorCode must not be blank");
        if (errorMessage != null && errorMessage.length() > 500) throw new IllegalArgumentException("errorMessage exceeds 500 characters");
        if (versionNo < 0) throw new IllegalArgumentException("versionNo must not be negative");
    }

    public static ReportExecution queue(Long id, Long sourceAppId, Long tenantId, Long reportDefinitionId, Long reportVersionId,
                                        Long requestedBy, Long executionPrincipalId, Long asyncJobId, String idempotencyKey,
                                        ReportTriggerType triggerType, ReportParameterEnvelope parameterEnvelope,
                                        String parameterDigest, String dataScopeDigest, String securityDigest,
                                        String compiledPlanDigest, Instant submittedAt, Long routeBindingId) {
        return new ReportExecution(id, sourceAppId, tenantId, reportDefinitionId, reportVersionId, requestedBy,
                executionPrincipalId, asyncJobId, idempotencyKey, triggerType, parameterEnvelope, parameterDigest,
                dataScopeDigest, securityDigest, compiledPlanDigest, ReportExecutionStatus.QUEUED, submittedAt,
                null, null, null, null, null, 0, requireBinding(routeBindingId));
    }

    public ReportExecution start(Long submittedAsyncJobId, Instant now) {
        if (!asyncJobId.equals(submittedAsyncJobId)) throw new IllegalArgumentException("asyncJobId does not match queued execution");
        requireState(ReportExecutionStatus.QUEUED);
        requireMonotonic(submittedAt, now);
        return copy(ReportExecutionStatus.RUNNING, now, null, null, null, snapshotId);
    }

    public ReportExecution succeed(Instant now) {
        requireState(ReportExecutionStatus.RUNNING);
        requireMonotonic(startedAt, now);
        return copy(ReportExecutionStatus.SUCCEEDED, startedAt, now, null, null, snapshotId);
    }

    public ReportExecution fail(String errorCode, String message, Instant now) {
        requireState(ReportExecutionStatus.RUNNING);
        requireMonotonic(startedAt, now);
        requireDigest(errorCode, "errorCode");
        String boundedMessage = message == null ? null : message.substring(0, Math.min(message.length(), 500));
        return copy(ReportExecutionStatus.FAILED, startedAt, now, errorCode, boundedMessage, snapshotId);
    }

    public ReportExecution cancel(Instant now) {
        if (status == ReportExecutionStatus.CANCELLED) return this;
        if (status == ReportExecutionStatus.SUCCEEDED || status == ReportExecutionStatus.FAILED) {
            throw new IllegalStateException(status + " ReportExecution is terminal");
        }
        Instant transitionAt = status == ReportExecutionStatus.QUEUED ? submittedAt : startedAt;
        requireMonotonic(transitionAt, now);
        return copy(ReportExecutionStatus.CANCELLED, startedAt, now, null, null, snapshotId);
    }

    public ReportExecution attachSnapshot(Long newSnapshotId) {
        if (status != ReportExecutionStatus.SUCCEEDED) {
            throw new IllegalStateException("Only SUCCEEDED ReportExecution can attach a snapshot");
        }
        requireId(newSnapshotId, "snapshotId");
        if (snapshotId != null) throw new IllegalStateException("Report execution already has a snapshot");
        return new ReportExecution(id, sourceAppId, tenantId, reportDefinitionId, reportVersionId, requestedBy,
                executionPrincipalId, asyncJobId, idempotencyKey, triggerType, parameterEnvelope, parameterDigest,
                dataScopeDigest, securityDigest, compiledPlanDigest, status, submittedAt, startedAt, finishedAt,
                errorCode, errorMessage, newSnapshotId, versionNo, routeBindingId);
    }

    private ReportExecution copy(ReportExecutionStatus newStatus, Instant newStartedAt, Instant newFinishedAt,
                                 String newErrorCode, String newErrorMessage, Long newSnapshotId) {
        return new ReportExecution(id, sourceAppId, tenantId, reportDefinitionId, reportVersionId, requestedBy,
                executionPrincipalId, asyncJobId, idempotencyKey, triggerType, parameterEnvelope, parameterDigest,
                dataScopeDigest, securityDigest, compiledPlanDigest, newStatus, submittedAt, newStartedAt,
                newFinishedAt, newErrorCode, newErrorMessage, newSnapshotId, versionNo + 1, routeBindingId);
    }

    private static Long requireBinding(Long id) { requireId(id,"routeBindingId"); return id; }

    private void requireState(ReportExecutionStatus expected) {
        if (status == ReportExecutionStatus.SUCCEEDED || status == ReportExecutionStatus.FAILED || status == ReportExecutionStatus.CANCELLED) {
            throw new IllegalStateException(status + " ReportExecution is terminal");
        }
        if (status != expected) throw new IllegalStateException(status + " ReportExecution cannot transition");
    }

    private static void requireMonotonic(Instant before, Instant now) {
        Objects.requireNonNull(now, "now");
        if (now.isBefore(before)) throw new IllegalArgumentException("timestamps must be monotonic");
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }

    private static void requireDigest(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
    }
}
