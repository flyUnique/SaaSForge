package io.saasforge.contract.adapter.file;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.port.ContractInstallationPreviewRepository.Request;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;

/** Guards the native preview job lifecycle before reserving or completing its output. */
public final class ContractInstallationPreviewExecutionGuard {
    public static final String ROLE = "CONTRACT_INSTALLATION_PREVIEW_PDF";
    private final AsyncJobRepository jobs;
    private final Clock clock;
    private final ContractInstallationPreviewExecutionAccessPort access;
    public ContractInstallationPreviewExecutionGuard(AsyncJobRepository jobs, Clock clock,
            ContractInstallationPreviewExecutionAccessPort access) {
        this.jobs = Objects.requireNonNull(jobs);
        this.clock = Objects.requireNonNull(clock);
        this.access = Objects.requireNonNull(access);
    }
    public void requireExecution(SecurityContext executor,Request request,AsyncJob submitted) {
        var actual=job(executor,request);
        var original=access.resolve(request);
        if (!original.appId().equals(request.appId()) || !original.tenantId().equals(request.operationTenantId())
                || !Objects.equals(original.sessionId(),request.sessionId()) || !Objects.equals(original.actor().actorId(),request.requestedBy())) throw denied();
        access.requireCurrent(original,request.purpose());
        if (!actual.jobId().equals(submitted.jobId()) || actual.attempts()!=submitted.attempts() || actual.attempts()<1 || actual.status()!=AsyncJobStatus.RUNNING
                || actual.cancellationRequestedAt()!=null || actual.timeoutAt()==null || !actual.timeoutAt().isAfter(clock.instant())
                || executor.actor().actorType()!=PrincipalType.SYSTEM || executor.actor().actorId()!=null
                || executor.authMethod()!=AuthenticationMethod.SYSTEM_EXECUTION || !Objects.equals(executor.executionReference(),"async_job:"+actual.jobId())) throw denied();
    }
    private AsyncJob job(SecurityContext context,Request request) {
        if (!context.appId().equals(request.appId()) || !context.tenantId().equals(request.operationTenantId()) || !request.expiresAt().isAfter(clock.instant())) throw denied();
        var job=jobs.findById(request.operationTenantId(),request.appId(),request.jobId()).orElseThrow(ContractInstallationPreviewExecutionGuard::denied);
        if (job.executionScope()!=ExecutionScope.APP || !job.sourceAppId().equals(request.appId()) || !job.tenantId().equals(request.operationTenantId())
                || !job.jobId().equals(request.jobId()) || !ContractInstallationPreviewSubmissionService.JOB_TYPE.equals(job.jobType())
                || !ContractInstallationPreviewSubmissionService.BIZ_TYPE.equals(job.bizType()) || !request.id().toString().equals(job.bizId())
                || job.requestedBy().actorType()!=PrincipalType.SYS_USER || !request.requestedBy().equals(job.requestedBy().actorId())
                || !job.payload().equals(Map.of("previewRequestId",request.id().toString(),"inputDigest",request.inputDigest()))) throw denied();
        return job;
    }
    private static IllegalStateException denied() {
        return new IllegalStateException("Native contract preview execution is no longer valid");
    }
}
