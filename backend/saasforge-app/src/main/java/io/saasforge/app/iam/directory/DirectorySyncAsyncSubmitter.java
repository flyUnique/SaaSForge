package io.saasforge.app.iam.directory;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.port.directory.DirectorySyncSubmissionPort;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
public final class DirectorySyncAsyncSubmitter implements DirectorySyncSubmissionPort {
    public static final String JOB_TYPE = "iam-directory-sync";
    private final AsyncJobService jobs;
    public DirectorySyncAsyncSubmitter(AsyncJobService jobs) { this.jobs = Objects.requireNonNull(jobs); }
    public Long submit(DirectorySyncRun run) {
        return jobs.submit(new SubmitAsyncJobCommand(run.tenantId(), run.sourceAppId(), JOB_TYPE,
                JOB_TYPE, run.runId().toString(), Map.of("runId", run.runId().toString()), 3,
                "directory-run:" + run.runId(), AsyncJobTriggerMode.SCHEDULED, 20, Duration.ofMinutes(10), null, true),
                new AsyncJobRequester(run.requestedBy().type(), run.requestedBy().id())).jobId();
    }
}
