package io.saasforge.dataexchange.application.export;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Objects;

/** The physical Worker claim and its accepted export snapshot, carried through artifact generation. */
public record ExportFileAttempt(Long tenantId, Long appId, Long jobId, int physicalAttempt, Instant startedAt,
                                AsyncJobRequester requester, ExportJobPayload payload) {

    public ExportFileAttempt {
        ExecutionScope.APP.validate(tenantId, appId);
        Objects.requireNonNull(jobId);
        Objects.requireNonNull(startedAt);
        Objects.requireNonNull(requester);
        Objects.requireNonNull(payload);
        if (jobId <= 0 || physicalAttempt < 1) throw new IllegalArgumentException("Export job claim required");
    }

    public static ExportFileAttempt from(AsyncJob job) {
        return new ExportFileAttempt(job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts(), job.startedAt(),
                job.requestedBy(), ExportJobPayload.fromPayload(job.payload()));
    }

    public boolean matches(AsyncJob job) {
        return job.status() == AsyncJobStatus.RUNNING && job.executionScope() == ExecutionScope.APP
                && jobId.equals(job.jobId()) && tenantId.equals(job.tenantId()) && appId.equals(job.sourceAppId())
                && physicalAttempt == job.attempts() && startedAt.equals(job.startedAt()) && requester.equals(job.requestedBy())
                && job.cancellationRequestedAt() == null
                && DataExchangeExportApplicationService.JOB_TYPE.equals(job.jobType())
                && DataExchangeExportApplicationService.BIZ_TYPE_TEMPLATE_VERSION.equals(job.bizType())
                && payload.templateVersionId().toString().equals(job.bizId())
                && payload.equals(ExportJobPayload.fromPayload(job.payload()));
    }

    public String executionReference() {
        return "exchange-export:job:" + jobId + ":attempt:" + physicalAttempt;
    }
}
