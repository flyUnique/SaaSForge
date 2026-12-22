package io.saasforge.app.iam.directory;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.port.directory.DirectoryExecutionAuthority;
import java.util.Objects;
public final class DirectorySyncJobAuthority implements DirectoryExecutionAuthority {
    private final AsyncJobRepository jobs;
    private final IamTenantService tenants;
    public DirectorySyncJobAuthority(AsyncJobRepository jobs, IamTenantService tenants) {
        this.jobs = Objects.requireNonNull(jobs); this.tenants = Objects.requireNonNull(tenants);
    }
    public void requireCurrent(DirectorySyncExecution execution) {
        var job = jobs.findById(execution.operationTenantId(), execution.sourceApp().appId(), execution.jobId()).orElseThrow();
        if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != execution.attempt()
                || !job.jobType().equals(DirectorySyncAsyncSubmitter.JOB_TYPE)
                || !job.bizType().equals(DirectorySyncAsyncSubmitter.JOB_TYPE)
                || !job.bizId().equals(execution.runId().toString())
                || !job.payload().equals(java.util.Map.of("runId", execution.runId().toString()))
                || !"ADMIN".equals(tenants.requireActiveTenantContext(execution.operationTenantId()).tenantType())) {
            throw new IllegalStateException("DIRECTORY_JOB_AUTHORITY_REVOKED");
        }
    }
}
