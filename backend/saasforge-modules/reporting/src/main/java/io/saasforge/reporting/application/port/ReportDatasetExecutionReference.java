package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

import java.util.Optional;
import java.util.regex.Pattern;

/** Application-only coordinates carried from the Report Job to its selected dataset. */
public record ReportDatasetExecutionReference(Long jobId, Long executionId, int attempt, Long datasetVersionId) {
    private static final String PREFIX = "report-execution:";
    private static final Pattern FORMAT = Pattern.compile("report-execution:([1-9][0-9]*):([1-9][0-9]*):([1-9][0-9]*):dataset:([1-9][0-9]*)");

    public static SecurityContext forJob(SecurityContext current, Long jobId, Long executionId, int attempt) {
        if (jobId == null || jobId <= 0 || executionId == null || executionId <= 0 || attempt <= 0
                || current.sessionId() != null) throw new IllegalArgumentException("REPORT_JOB_REFERENCE_INVALID");
        return withReference(current, PREFIX + jobId + ":" + executionId + ":" + attempt);
    }

    public static SecurityContext forDataset(SecurityContext current, Long versionId) {
        if (current.executionReference() == null || !current.executionReference().startsWith(PREFIX)) return current;
        return withReference(current, current.executionReference() + ":dataset:" + versionId);
    }

    public static Optional<ReportDatasetExecutionReference> selected(SecurityContext current) {
        if (current.sessionId() != null || current.executionReference() == null) return Optional.empty();
        var match = FORMAT.matcher(current.executionReference());
        if (!match.matches()) return Optional.empty();
        return Optional.of(new ReportDatasetExecutionReference(Long.valueOf(match.group(1)), Long.valueOf(match.group(2)),
                Integer.parseInt(match.group(3)), Long.valueOf(match.group(4))));
    }

    private static SecurityContext withReference(SecurityContext current, String reference) {
        return new SecurityContext(current.tenantContext(), current.appContext(), current.tenantIds(), current.actor(),
                current.roleCodes(), current.permissionCodes(), current.dataScopes(), current.primaryOrgId(),
                current.orgIds(), current.positionIds(), current.traceId(), current.authMethod(), current.sessionId(), reference);
    }
}
