package io.saasforge.dataexchange.application.export;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

/** Immutable acceptance of a new logical export by the dedicated SYS_USER entry point. */
public record ExportAcceptance(Long tenantId, Long sourceAppId, Long jobId, Long templateVersionId,
                               Long acceptedBy, Instant acceptedAt) {
    public ExportAcceptance {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (Objects.requireNonNull(jobId) <= 0 || Objects.requireNonNull(templateVersionId) <= 0
                || Objects.requireNonNull(acceptedBy) <= 0) {
            throw new IllegalArgumentException("Exact export acceptance coordinates required");
        }
        Objects.requireNonNull(acceptedAt);
    }

    public boolean matches(AsyncJob job) {
        return job.executionScope() == ExecutionScope.APP && tenantId.equals(job.tenantId())
                && sourceAppId.equals(job.sourceAppId()) && jobId.equals(job.jobId())
                && DataExchangeExportApplicationService.JOB_TYPE.equals(job.jobType())
                && DataExchangeExportApplicationService.BIZ_TYPE_TEMPLATE_VERSION.equals(job.bizType())
                && templateVersionId.toString().equals(job.bizId())
                && job.requestedBy() != null && job.requestedBy().actorType() == PrincipalType.SYS_USER
                && acceptedBy.equals(job.requestedBy().actorId()) && acceptedAt.equals(job.createdAt());
    }
}
