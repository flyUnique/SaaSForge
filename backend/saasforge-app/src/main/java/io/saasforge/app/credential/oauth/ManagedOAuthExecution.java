package io.saasforge.app.credential.oauth;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.oauth.OAuthExecutionContextPort;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;

import java.time.Clock;

/** Native operation records are the execution authority; payloads cannot invent a scope or actor. */
public final class ManagedOAuthExecution implements OAuthExecutionContextPort {
    private static final String PREFIX = "credential-oauth-operation:";
    private final OAuthRepository oauth;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final Clock clock;
    private final io.saasforge.asynctask.port.AsyncJobRepository jobs;
    public ManagedOAuthExecution(OAuthRepository oauth, AppContextResolver apps, IamTenantService tenants, Clock clock, io.saasforge.asynctask.port.AsyncJobRepository jobs) {
        this.oauth = oauth; this.apps = apps; this.tenants = tenants; this.clock = clock; this.jobs = java.util.Objects.requireNonNull(jobs);
    }
    @Override public CredentialUseContext restore(OAuthTokenOperation snapshot) {
        var current = oauth.operation(snapshot.scope(), snapshot.id(), false).orElseThrow(ManagedOAuthExecution::denied);
        if (!current.sameAuthority(snapshot) || current.key().owner() != OAuthTokenCacheKey.Owner.BINDING) throw denied();
        var security = SecurityContext.systemExecution(tenants.requireActiveTenantContext(current.scope().tenantId()),
                apps.requireAppContext(current.scope().appId()), current.nativeExecutionReference(), current.nativeExecutionReference());
        var use = new CredentialUseContext(security, current.consumer(), current.usePurpose(), current.resourceTarget(),
                current.requestDeadline(), current.nativeExecutionReference(), current.consumerVersion());
        authorize(use);
        return use;
    }
    public void authorize(CredentialUseContext context) {
        try {
            if (context.securityContext().authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                    || !context.executionReference().equals(context.securityContext().executionReference())
                    || !context.executionReference().startsWith(PREFIX)) throw denied();
            Long id = LongValueContract.positiveString(context.executionReference().substring(PREFIX.length()), "operationId");
            var operation = oauth.operation(context.scope(), id, false).orElseThrow(ManagedOAuthExecution::denied);
            if (operation.state() != OAuthTokenOperation.State.PREPARED || operation.execution() == null || !clock.instant().isBefore(operation.requestDeadline())
                    || !context.executionReference().equals(operation.nativeExecutionReference()) || !context.consumer().equals(operation.consumer())
                    || context.consumerVersion() != operation.consumerVersion() || !context.purpose().equals(operation.usePurpose())
                    || !context.target().equals(operation.resourceTarget()) || context.deadline().isAfter(operation.requestDeadline())) throw denied();
            requireJob(operation.scope(), operation.id(), operation.execution().jobId(), operation.execution().attempt(), false, false);
            apps.requireAppContext(operation.scope().appId());
            tenants.requireActiveTenantContext(operation.scope().tenantId());
        } catch (IllegalArgumentException invalid) { throw denied(); }
    }
    @Override public void requireRunningJob(io.saasforge.credential.core.model.CredentialScope scope, Long operationId, Long jobId, int attempt) {
        requireJob(scope, operationId, jobId, attempt, false, true);
    }
    @Override public void requireTerminatedJob(io.saasforge.credential.core.model.CredentialScope scope, Long operationId, Long jobId, int attempt) {
        requireJob(scope, operationId, jobId, attempt, true, true);
    }
    private void requireJob(io.saasforge.credential.core.model.CredentialScope scope, Long operationId, Long jobId,
            int attempt, boolean terminal, boolean lock) {
        var job = (lock ? jobs.findByIdForUpdate(scope.tenantId(), scope.appId(), jobId)
                : jobs.findById(scope.tenantId(), scope.appId(), jobId)).orElseThrow(ManagedOAuthExecution::denied);
        var association = jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, scope.tenantId(), scope.appId(),
                OAuthNativeJobScheduler.idempotencyKey(operationId)).orElseThrow(ManagedOAuthExecution::denied);
        var operation = oauth.operation(scope, operationId, false).orElseThrow(ManagedOAuthExecution::denied);
        boolean ended = java.util.Set.of(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED,
                io.saasforge.asynctask.core.AsyncJobStatus.FAILED, io.saasforge.asynctask.core.AsyncJobStatus.TIMEOUT,
                io.saasforge.asynctask.core.AsyncJobStatus.CANCELLED).contains(job.status());
        if (job.executionScope() != io.saasforge.security.ExecutionScope.APP || !scope.appId().equals(job.sourceAppId())
                || !scope.tenantId().equals(job.tenantId()) || !jobId.equals(association.jobId()) || job.attempts() != attempt
                || !OAuthNativeJobScheduler.JOB_TYPE.equals(job.jobType()) || !OAuthNativeJobScheduler.BIZ_TYPE.equals(job.bizType())
                || !operation.deadline().equals(job.timeoutAt())
                || !operationId.toString().equals(job.bizId()) || !java.util.Map.of("operationId", operationId.toString()).equals(job.payload())
                || (terminal ? !ended : job.status() != io.saasforge.asynctask.core.AsyncJobStatus.RUNNING
                        || job.cancellationRequestedAt() != null)) throw denied();
    }
    private static CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN, "OAUTH_EXECUTION_DENIED"); }
}
