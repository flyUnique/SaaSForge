package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Objects;

/** The native job owns the current execution window, including a manual retry's renewed deadline. */
public final class FileParseExecutionDeadline {

    private final AsyncJobRepository jobs;

    public FileParseExecutionDeadline(AsyncJobRepository jobs) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
    }

    public Instant require(FileParseRequestSnapshot request) {
        return requireJob(request).timeoutAt();
    }

    AsyncJob requireJob(FileParseRequestSnapshot request) {
        Objects.requireNonNull(request, "request must not be null");
        AsyncJob job = jobs.findById(request.tenantId(), request.sourceAppId(), request.asyncJobId())
                .filter(value -> matches(request, value))
                .orElseThrow(() -> new IllegalStateException("file parse async job identity is unavailable"));
        if (job.timeoutAt() == null) {
            throw new IllegalStateException("file parse async job deadline is unavailable");
        }
        return job;
    }

    public static boolean matches(FileParseRequestSnapshot request, AsyncJob job) {
        return job.executionScope() == ExecutionScope.APP
                && request.tenantId().equals(job.tenantId())
                && request.sourceAppId().equals(job.sourceAppId())
                && request.asyncJobId().equals(job.jobId())
                && FileParseRequestSubmissionService.JOB_TYPE.equals(job.jobType())
                && request.bizType().equals(job.bizType())
                && request.bizId().equals(job.bizId())
                && request.requestId().toString().equals(Objects.toString(job.payload().get("requestId"), null));
    }
}
