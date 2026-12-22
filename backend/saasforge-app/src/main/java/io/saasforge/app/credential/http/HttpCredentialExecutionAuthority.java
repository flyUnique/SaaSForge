package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.oauth.ManagedOAuthExecution;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.scheduledtask.adapter.http.ScheduledHttpCallbackAsyncJobHandler;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;

/** Authorizes persisted HTTP AsyncJobs and their optional scheduled entry point. */
public final class HttpCredentialExecutionAuthority {
    private final AsyncJobRepository jobs;
    private final ScheduledTaskTriggerRecordRepository triggers;
    private final CurrentCredentialUser users;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final ManagedOAuthExecution oauth;
    private final java.util.List<HttpExecutionOwnerPolicy> owners;

    public HttpCredentialExecutionAuthority(AsyncJobRepository jobs, ScheduledTaskTriggerRecordRepository triggers,
            CurrentCredentialUser users, AppContextResolver apps, IamTenantService tenants) {
        this(jobs, triggers, users, apps, tenants, null);
    }

    public HttpCredentialExecutionAuthority(AsyncJobRepository jobs, ScheduledTaskTriggerRecordRepository triggers,
            CurrentCredentialUser users, AppContextResolver apps, IamTenantService tenants, ManagedOAuthExecution oauth) {
        this(jobs,triggers,users,apps,tenants,oauth,java.util.List.of());
    }

    public HttpCredentialExecutionAuthority(AsyncJobRepository jobs,ScheduledTaskTriggerRecordRepository triggers,
            CurrentCredentialUser users,AppContextResolver apps,IamTenantService tenants,ManagedOAuthExecution oauth,
            java.util.List<HttpExecutionOwnerPolicy> owners) {
        this.owners=java.util.List.copyOf(owners);
        if (this.owners.stream().map(HttpExecutionOwnerPolicy::jobType).distinct().count()!=this.owners.size()) {
            throw new IllegalArgumentException("HTTP_EXECUTION_OWNER_DUPLICATED");
        }
        this.jobs = jobs;
        this.triggers = triggers;
        this.users = users;
        this.apps = apps;
        this.tenants = tenants;
        this.oauth = oauth;
    }

    public void authorize(CredentialUseContext context) {
        if (context.securityContext().authMethod() != AuthenticationMethod.SYSTEM_EXECUTION) {
            users.require(context.securityContext(), "credential:material:use", "http-client:profile:write");
            return;
        }
        try {
            String ref = context.executionReference();
            if (ref.startsWith("credential-oauth-operation:")) {
                if (oauth == null) throw denied();
                oauth.authorize(context);
                return;
            }
            if (!ref.equals(context.securityContext().executionReference()) || !ref.startsWith("async-job:")) throw denied();
            Long id = LongValueContract.positiveString(ref.substring("async-job:".length()), "jobId");
            var job = jobs.findById(context.scope().tenantId(), context.scope().appId(), id).orElseThrow(HttpCredentialExecutionAuthority::denied);
            if (!id.equals(job.jobId()) || job.executionScope() != ExecutionScope.APP
                    || !context.scope().appId().equals(job.sourceAppId()) || !context.scope().tenantId().equals(job.tenantId())
                    || job.status() != AsyncJobStatus.RUNNING) throw denied();
            var owner=owners.stream().filter(policy -> policy.jobType().equals(job.jobType())).findFirst();
            if (owner.isPresent()) { owner.orElseThrow().authorize(context,job); return; }
            if (!context.consumer().id().equals(LongValueContract.positiveString(job.payload().get("profileId"), "profileId"))) throw denied();
            if (io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler.JOB_TYPE.equals(job.jobType())) {
                io.saasforge.app.httpclient.config.HttpCallbackUserAuthority.restore(users, job);
                apps.requireAppContext(job.sourceAppId());
                tenants.requireActiveTenantContext(job.tenantId());
                return;
            }
            if (!ScheduledHttpCallbackAsyncJobHandler.JOB_TYPE.equals(job.jobType()) || !"scheduled_task".equals(job.bizType())) throw denied();
            Long scheduleId = LongValueContract.positiveString(job.bizId(), "scheduleId");
            var matches = triggers.findRunningByAsyncJobId(job.tenantId(), job.sourceAppId(), job.jobId());
            if (matches.size() != 1) throw denied();
            var trigger = matches.getFirst();
            if (trigger.executionScope() != ExecutionScope.APP || trigger.status() != ScheduledTaskTriggerStatus.RUNNING
                    || !job.tenantId().equals(trigger.tenantId()) || !job.sourceAppId().equals(trigger.sourceAppId())
                    || !job.jobId().equals(trigger.asyncJobId()) || !scheduleId.equals(trigger.scheduleId())) throw denied();
            apps.requireAppContext(job.sourceAppId());
            tenants.requireActiveTenantContext(job.tenantId());
        } catch (IllegalArgumentException invalid) {
            throw denied();
        }
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_EXECUTION_DENIED");
    }
}
