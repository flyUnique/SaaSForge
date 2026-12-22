package io.saasforge.app.credential.jdbc;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHandler;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportDatasetExecutionReference;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import static io.saasforge.app.credential.jdbc.JdbcExecutionAuthority.denied;

final class JdbcReportExecutionAuthority {
    private final AsyncJobRepository jobs;
    private final ReportExecutionRepository executions;
    private final ReportVersionDependencyRepository dependencies;
    private final ReportExecutionContextPort contexts;
    private final ReportDatasetReleasePort release;
    private final ReportSecurityDigests digests;
    private final BiDatasetRepository datasets;
    private final Clock clock;

    JdbcReportExecutionAuthority(AsyncJobRepository jobs, ReportExecutionRepository executions,
            ReportVersionDependencyRepository dependencies, ReportExecutionContextPort contexts,
            ReportDatasetReleasePort release, ReportSecurityDigests digests, BiDatasetRepository datasets, Clock clock) {
        this.jobs = jobs;
        this.executions = executions;
        this.dependencies = dependencies;
        this.contexts = contexts;
        this.release = release;
        this.digests = digests;
        this.datasets = datasets;
        this.clock = clock;
    }

    record Use(SecurityContext requester, String reference, Instant deadline) { }

    Use require(SecurityContext original, ReportDatasetExecutionReference selected, Long queryVersionId,
            Long releaseBindingId, boolean lock) {
        Long appId = original.appId();
        Long tenantId = original.tenantId();
        var job = (lock ? jobs.findByIdForUpdate(tenantId, appId, selected.jobId())
                : jobs.findById(tenantId, appId, selected.jobId())).orElseThrow(JdbcExecutionAuthority::denied);
        if (job.status() != AsyncJobStatus.RUNNING || job.executionScope() != ExecutionScope.APP
                || !ReportExecutionAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || !ReportExecutionAsyncJobHandler.BIZ_TYPE.equals(job.bizType())
                || job.attempts() != selected.attempt() || job.cancellationRequestedAt() != null
                || job.timeoutAt() == null || !job.timeoutAt().isAfter(clock.instant())
                || !selected.executionId().toString().equals(job.bizId())
                || !job.bizId().equals(job.payload().get("executionId"))
                || !original.appCode().equals(job.payload().get("sourceAppCode"))) throw denied();

        var run = (lock ? executions.findByIdForUpdate(appId, tenantId, selected.executionId())
                : executions.findById(appId, tenantId, selected.executionId())).orElseThrow(JdbcExecutionAuthority::denied);
        if (!run.asyncJobId().equals(job.jobId()) || run.status() != ReportExecutionStatus.RUNNING
                || job.requestedBy() == null || job.requestedBy().actorType() != PrincipalType.SYS_USER
                || !run.requestedBy().equals(job.requestedBy().actorId())
                || !run.executionPrincipalId().equals(original.actor().actorId())) throw denied();
        var current = contexts.reload(run.executionPrincipalId(), tenantId, appId, original.appCode());
        if (current.actor().actorType() != PrincipalType.SYS_USER || !current.hasPermission(ReportingPermissionCodes.EXECUTION_RUN)
                || !run.securityDigest().equals(digests.securityContext(current))
                || !run.dataScopeDigest().equals(digests.dataScope(current))) throw denied();

        var dependency = dependencies.findByVersion(appId, run.reportVersionId()).stream()
                .filter(value -> value.dependencyType() == ReportDependencyType.BI_DATASET_VERSION
                        && selected.datasetVersionId().equals(value.resourceId()))
                .findFirst().orElseThrow(JdbcExecutionAuthority::denied);
        var route = run.routeBindingId() == null ? null : release.resolve(current, run.routeBindingId(), selected.datasetVersionId());
        if (!Objects.equals(releaseBindingId, route == null ? null : route.environmentBindingRevisionId())) throw denied();
        var dataset = (releaseBindingId == null ? datasets.findPinnedAggregate(appId, selected.datasetVersionId())
                : datasets.findInstalledAggregate(appId, releaseBindingId, selected.datasetVersionId()))
                .orElseThrow(JdbcExecutionAuthority::denied);
        if (!queryVersionId.equals(dataset.exchangeQueryVersionId()) || !dependency.contentDigest().equals(dataset.contentDigest())) throw denied();
        return new Use(current, original.executionReference() + ":query:" + queryVersionId, job.timeoutAt());
    }
}
