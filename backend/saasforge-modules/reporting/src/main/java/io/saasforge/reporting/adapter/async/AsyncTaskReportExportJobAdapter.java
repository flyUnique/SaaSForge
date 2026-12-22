package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportExportAsyncJobPort;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.util.Objects;
import java.util.function.BooleanSupplier;

public final class AsyncTaskReportExportJobAdapter implements ReportExportAsyncJobPort {
    private final AsyncJobService jobs;
    private final AsyncJobRepository repository;
    private final BooleanSupplier managedOutput;

    public AsyncTaskReportExportJobAdapter(AsyncJobService jobs, AsyncJobRepository repository, BooleanSupplier managedOutput) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.managedOutput = Objects.requireNonNull(managedOutput, "managedOutput");
    }

    @Override public Submission submit(SubmitRequest request) {
        boolean managed = managedOutput.getAsBoolean();
        repository.lockSubmission(ExecutionScope.APP, request.tenantId(), request.sourceAppId(), request.idempotencyKey());
        var existing = jobs.findByIdempotencyKey(ExecutionScope.APP, request.tenantId(), request.sourceAppId(), request.idempotencyKey());
        if (existing.isPresent()) return submission(requireMatching(existing.get(), request, managed), false);
        var command = new SubmitAsyncJobCommand(request.tenantId(), request.sourceAppId(),
                ReportExportAsyncJobHandler.JOB_TYPE, ReportExportAsyncJobHandler.BIZ_TYPE, request.exportId().toString(),
                ReportExportAttempt.payload(request.exportId(), request.snapshotId(), request.sourceAppCode(), managed),
                request.maxAttempts(), request.idempotencyKey(), AsyncJobTriggerMode.THREAD, 0, request.timeout());
        var created = jobs.submit(command, new AsyncJobRequester(PrincipalType.SYS_USER, request.principalId()));
        return submission(requireMatching(created, request, managed), true);
    }

    private static AsyncJob requireMatching(AsyncJob job, SubmitRequest request, boolean managed) {
        Long canonicalExportId = parseExportId(job.bizId());
        if (!Objects.equals(job.sourceAppId(), request.sourceAppId())
                || !ReportExportAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || !ReportExportAsyncJobHandler.BIZ_TYPE.equals(job.bizType())
                || job.requestedBy().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(job.requestedBy().actorId(), request.principalId())
                || !ReportExportAttempt.payload(canonicalExportId, request.snapshotId(), request.sourceAppCode(), managed).equals(job.payload())) {
            throw new IllegalArgumentException("idempotencyKey is already used by another report export");
        }
        return job;
    }

    private static Submission submission(AsyncJob job, boolean created) {
        return new Submission(job.jobId(), parseExportId(job.bizId()), created);
    }

    private static Long parseExportId(String value) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed <= 0) throw new NumberFormatException();
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("async job bizId is not a report export id", exception);
        }
    }
}
