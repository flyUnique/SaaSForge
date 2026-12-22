package io.saasforge.app.iam.directory;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import org.springframework.jdbc.core.JdbcOperations;

import java.util.Objects;
import java.util.Set;

public final class DirectorySyncJobReconciler implements AsyncJobReconciliationContributor {
    private static final Set<AsyncJobStatus> TERMINAL = Set.of(
            AsyncJobStatus.FAILED, AsyncJobStatus.CANCELLED, AsyncJobStatus.TIMEOUT, AsyncJobStatus.SUCCEEDED);

    private final JdbcOperations jdbc;
    private final DirectorySyncRunRepository runs;
    private final AsyncJobRepository jobs;
    private final DirectorySyncApplicationService sync;

    public DirectorySyncJobReconciler(JdbcOperations jdbc, DirectorySyncRunRepository runs,
            AsyncJobRepository jobs, DirectorySyncApplicationService sync) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.runs = Objects.requireNonNull(runs);
        this.jobs = Objects.requireNonNull(jobs);
        this.sync = Objects.requireNonNull(sync);
    }

    @Override
    public void reconcile(int limit) {
        if (limit <= 0) {
            return;
        }

        var candidates = jdbc.query("""
                select r.source_app_id, r.tenant_id, r.id, r.job_id
                  from iam_user_directory_sync_run r
                  join async_job j on j.job_id = r.job_id
                       and j.tenant_id = r.tenant_id and j.source_app_id = r.source_app_id
                       and j.execution_scope = 'APP' and j.biz_id = r.id::text
                       and j.job_type = ? and j.biz_type = j.job_type
                 where r.status in ('QUEUED', 'RUNNING') and r.job_id is not null
                   and j.status in ('FAILED', 'CANCELLED', 'TIMEOUT', 'SUCCEEDED')
                 order by r.requested_at, r.id
                 limit ?
                """, (row, index) -> new TerminalRun(row.getLong("source_app_id"), row.getLong("tenant_id"),
                row.getLong("id"), row.getLong("job_id")), DirectorySyncAsyncSubmitter.JOB_TYPE, limit);
        candidates.forEach(this::reconcile);
    }

    private void reconcile(TerminalRun candidate) {
        jobs.findById(candidate.tenantId(), candidate.appId(), candidate.jobId())
                .filter(job -> isTerminalFor(job, candidate.runId()))
                .ifPresent(job -> runs.findScoped(candidate.appId(), candidate.tenantId(), candidate.runId())
                        .filter(run -> candidate.jobId().equals(run.jobId()) && !run.status().terminal())
                        .ifPresent(run -> sync.reconcileTerminalJob(run, job.jobId(), "DIRECTORY_JOB_" + job.status().name())));
    }

    private static boolean isTerminalFor(AsyncJob job, Long runId) {
        return TERMINAL.contains(job.status())
                && DirectorySyncAsyncSubmitter.JOB_TYPE.equals(job.jobType())
                && DirectorySyncAsyncSubmitter.JOB_TYPE.equals(job.bizType())
                && runId.toString().equals(job.bizId());
    }

    record TerminalRun(Long appId, Long tenantId, Long runId, Long jobId) { }
}
