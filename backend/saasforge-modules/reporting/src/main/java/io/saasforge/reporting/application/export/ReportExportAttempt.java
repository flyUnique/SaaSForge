package io.saasforge.reporting.application.export;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Exact APP worker claim for a durably accepted report export. */
public record ReportExportAttempt(Long sourceAppId, Long tenantId, Long jobId, Long exportId, Long snapshotId,
                                  String sourceAppCode, Long requesterId, int attempt, Instant startedAt, boolean managedOutput) {
    public static final String JOB_TYPE = "REPORT_EXPORT";
    public static final String BIZ_TYPE = "report-export";
    public static final String IDEMPOTENCY_PREFIX = "report-export-";
    public static final String STORAGE_PROTOCOL_KEY = "storageProtocol";
    public static final String MANAGED_OUTPUT_PROTOCOL = "REPORT_EXPORT_MANAGED_V1";

    public ReportExportAttempt {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        Objects.requireNonNull(startedAt, "startedAt");
        if (!positive(jobId) || !positive(exportId) || !positive(snapshotId) || !positive(requesterId)
                || sourceAppCode == null || sourceAppCode.isBlank() || attempt < 1) {
            throw new IllegalArgumentException("Report export worker claim is required");
        }
    }

    public static ReportExportAttempt from(AsyncJob job) {
        if (job == null || job.executionScope() != ExecutionScope.APP
                || !positive(job.sourceAppId()) || !positive(job.tenantId()) || job.requestedBy() == null
                || job.startedAt() == null || job.payload() == null
                || !(job.payload().get("snapshotId") instanceof String snapshot)
                || !(job.payload().get("sourceAppCode") instanceof String appCode)) {
            throw new IllegalArgumentException("Report export worker claim is required");
        }
        var claim = new ReportExportAttempt(job.sourceAppId(), job.tenantId(), job.jobId(),
                LongValueContract.positiveString(job.bizId(), "exportId"), LongValueContract.positiveString(snapshot, "snapshotId"),
                appCode, job.requestedBy().actorId(), job.attempts(), job.startedAt(),
                MANAGED_OUTPUT_PROTOCOL.equals(job.payload().get(STORAGE_PROTOCOL_KEY)));
        if (!claim.matches(job)) throw new IllegalArgumentException("Report export worker claim does not match the job");
        return claim;
    }

    public boolean matches(AsyncJob job) {
        return job.status() == AsyncJobStatus.RUNNING && job.executionScope() == ExecutionScope.APP
                && job.cancellationRequestedAt() == null && JOB_TYPE.equals(job.jobType()) && BIZ_TYPE.equals(job.bizType())
                && jobId.equals(job.jobId()) && tenantId.equals(job.tenantId()) && sourceAppId.equals(job.sourceAppId())
                && exportId.toString().equals(job.bizId()) && attempt == job.attempts() && startedAt.equals(job.startedAt())
                && job.requestedBy() != null && job.requestedBy().actorType() == PrincipalType.SYS_USER
                && requesterId.equals(job.requestedBy().actorId())
                && payload(exportId, snapshotId, sourceAppCode, managedOutput).equals(job.payload());
    }

    public static Map<String, Object> payload(Long exportId, Long snapshotId, String appCode, boolean managedOutput) {
        if (!managedOutput) return Map.of("exportId", exportId.toString(), "snapshotId", snapshotId.toString(), "sourceAppCode", appCode);
        return Map.of("exportId", exportId.toString(), "snapshotId", snapshotId.toString(), "sourceAppCode", appCode,
                STORAGE_PROTOCOL_KEY, MANAGED_OUTPUT_PROTOCOL);
    }

    public boolean isCurrent(AsyncJob job, Instant now) {
        return matches(job) && job.timeoutAt() != null && job.timeoutAt().isAfter(now);
    }

    public boolean matchesExport(ReportExport export) {
        return exportId.equals(export.id()) && sourceAppId.equals(export.sourceAppId()) && tenantId.equals(export.tenantId())
                && jobId.equals(export.asyncJobId()) && snapshotId.equals(export.snapshotId()) && requesterId.equals(export.requestedBy());
    }

    public String executionReference() {
        return "report-export:job:" + jobId;
    }

    public String dispatchReference() {
        return executionReference() + ":attempt:" + attempt;
    }

    private static boolean positive(Long value) {
        return value != null && value > 0;
    }
}
