package io.saasforge.app.iam.directory;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectorySyncRunStatus;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
public final class DirectorySyncAsyncJobHandler implements AsyncJobHandler {
    private final DirectorySyncApplicationService sync;
    private final AppContextResolver apps;
    public DirectorySyncAsyncJobHandler(DirectorySyncApplicationService sync, AppContextResolver apps) {
        this.sync = Objects.requireNonNull(sync); this.apps = Objects.requireNonNull(apps);
    }
    public String jobType() { return DirectorySyncAsyncSubmitter.JOB_TYPE; }
    public AsyncJobResult handle(AsyncJob job) {
        if (job.executionScope() != ExecutionScope.APP || !job.payload().keySet().equals(Set.of("runId"))
                || !(job.payload().get("runId") instanceof String run) || !run.matches("[1-9][0-9]{0,18}")
                || !job.bizType().equals(jobType()) || !job.bizId().equals(run)) {
            return AsyncJobResult.permanentFailure("DIRECTORY_JOB_SCOPE_MISMATCH");
        }
        try {
            Long runId = Long.valueOf(run);
            var result = sync.execute(new DirectorySyncExecution(runId, job.jobId(), job.attempts(),
                    apps.requireAppContext(job.sourceAppId()), job.tenantId(), 1L));
            if (result.status() == DirectorySyncRunStatus.FAILED) { return AsyncJobResult.permanentFailure("DIRECTORY_RUN_FAILED"); }
            return AsyncJobResult.success(Map.of("runId", result.runId().toString(), "scanComplete", result.scanComplete(),
                    "status", result.status().name(), "processedCount", Long.toString(result.counts().processed())));
        } catch (RuntimeException failure) {
            return AsyncJobResult.failure("DIRECTORY_SYNC_RETRY");
        }
    }
}
