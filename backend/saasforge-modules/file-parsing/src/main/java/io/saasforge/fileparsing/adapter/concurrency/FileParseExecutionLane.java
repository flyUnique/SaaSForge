package io.saasforge.fileparsing.adapter.concurrency;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.fileparsing.application.scheduling.FileParseWorkload;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import java.util.Objects;

/** Two reserved capacities reuse the existing bounded admission; no second durable queue. */
public final class FileParseExecutionLane implements AsyncJobExecutionLane, AutoCloseable {
    private final FileParseExecutionController controller;

    public FileParseExecutionLane(FileParseWorkload workload, int capacity) {
        this(workload, capacity, capacity);
    }
    public FileParseExecutionLane(FileParseWorkload workload, int capacity, int perTenant) {
        Objects.requireNonNull(workload);
        if (capacity < 1 || capacity > 32) throw new IllegalArgumentException("lane capacity must be 1 to 32");
        var settings = new FileParsingProperties.Execution();
        settings.setVirtualThreadsEnabled(true);
        settings.setMaxConcurrentJobs(capacity);
        settings.setMaxConcurrentJobsPerTenant(Math.min(capacity, perTenant));
        settings.setThreadNamePrefix("file-parse-" + workload.name().toLowerCase() + "-");
        controller = new FileParseExecutionController(settings, job ->
                (FileParseRequestSubmissionService.JOB_TYPE.equals(job.jobType())
                        || io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.JOB_TYPE.equals(job.jobType())
                        || io.saasforge.fileparsing.application.tooldebug.ToolDebugService.JOB_TYPE.equals(job.jobType()))
                        && FileParseWorkload.from(job.payload()) == workload);
    }
    @Override public boolean supports(AsyncJob job) { return controller.supports(job); }
    @Override public boolean tryExecute(AsyncJob job, Runnable command) { return controller.tryExecute(job, command); }
    @Override public void close() { controller.close(); }
}
