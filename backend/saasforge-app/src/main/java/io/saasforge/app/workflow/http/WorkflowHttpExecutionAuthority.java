package io.saasforge.app.workflow.http;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.app.credential.http.HttpExecutionOwnerPolicy;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoader;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;

import java.time.Clock;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;

final class WorkflowHttpExecutionAuthority implements HttpExecutionOwnerPolicy {
    static final String PROFILE_RESOURCE = "http-client:profile";
    static final String PROFILE_READ = "http-client:profile:read";
    static final String PROFILE_USE = "http-client:profile:write";
    static final String MATERIAL_USE = "credential:material:use";

    private final WorkflowHttpJobStore bindings;
    private final AsyncJobRepository jobs;
    private final WorkflowInstanceRepository instances;
    private final WorkflowGraphRunRepository graph;
    private final WorkflowPublishedReleaseLoader releases;
    private final WorkflowRunExecutionAuthorityRepository authorities;
    private final HttpEndpointProfileRepository profiles;
    private final CurrentCredentialUser users;
    private final Clock clock;

    WorkflowHttpExecutionAuthority(WorkflowHttpJobStore bindings, AsyncJobRepository jobs,
            WorkflowInstanceRepository instances, WorkflowGraphRunRepository graph, WorkflowPublishedReleaseLoader releases,
            WorkflowRunExecutionAuthorityRepository authorities, HttpEndpointProfileRepository profiles,
            CurrentCredentialUser users, Clock clock) {
        this.bindings = bindings;
        this.jobs = jobs;
        this.instances = instances;
        this.graph = graph;
        this.releases = releases;
        this.authorities = authorities;
        this.profiles = profiles;
        this.users = users;
        this.clock = clock;
    }

    record Execution(WorkflowHttpJobStore.Binding binding, HttpCallRequest request, SecurityContext user,
                     HttpEndpointProfile profile) { }

    @Override public String jobType() { return WorkflowHttpJobHandler.JOB_TYPE; }

    @Override
    public void authorize(CredentialUseContext context, AsyncJob persistedJob) {
        var execution = lockActive(persistedJob, false);
        if (!execution.request().profileId().equals(context.consumer().id())
                || execution.profile().versionNo() != context.consumerVersion()
                || !execution.profile().resolveTargetUri(execution.request().path()).equals(context.target())
                || context.deadline().isAfter(execution.binding().deadline())) {
            throw denied();
        }
    }

    Execution lockActive(AsyncJob supplied, boolean lockProfile) {
        var key = key(supplied);
        var binding = bindings.find(key).orElseThrow(WorkflowHttpExecutionAuthority::denied);
        // Cancellation and signal completion use the same aggregate lock. Job result hooks run after persistence.
        var instance = instances.findByIdForUpdate(key.tenantId(), binding.instanceId())
                .filter(row -> row.sourceAppId().equals(key.appId()) && row.status() == WorkflowInstanceStatus.ACTIVE)
                .orElseThrow(WorkflowHttpExecutionAuthority::denied);
        var current = jobs.findByIdForUpdate(key.tenantId(), key.appId(), key.jobId())
                .orElseThrow(WorkflowHttpExecutionAuthority::denied);
        requireBoundJob(binding, current);
        binding = bindings.find(key).orElseThrow(WorkflowHttpExecutionAuthority::denied);
        if (current.status() != AsyncJobStatus.RUNNING || current.attempts() != 1 || supplied.attempts() != 1
                || current.versionNo() != supplied.versionNo() || current.cancellationRequestedAt() != null
                || !clock.instant().isBefore(binding.deadline()) || binding.dispatchedAt() != null
                || binding.settledAt() != null || binding.requestDigest() == null) {
            throw denied();
        }
        var run = graph.findNodeRunForUpdate(key.tenantId(), binding.nodeRunId())
                .orElseThrow(WorkflowHttpExecutionAuthority::denied);
        if (!run.workflowInstanceId().equals(instance.instanceId()) || run.nodeType() != WorkflowNodeType.HTTP
                || run.status() != WorkflowNodeRunStatus.WAITING_SIGNAL || !binding.deadline().equals(run.deadlineAt())) {
            throw denied();
        }
        var latest = graph.findAttempts(key.tenantId(), instance.instanceId()).stream()
                .filter(attempt -> attempt.nodeRunId().equals(run.id()))
                .max(Comparator.comparingInt(WorkflowNodeAttempt::attemptNo).thenComparing(WorkflowNodeAttempt::id))
                .orElseThrow(WorkflowHttpExecutionAuthority::denied);
        var subscription = graph.findOwnedSignalSubscription(key.tenantId(), binding.subscriptionId(), false)
                .orElseThrow(WorkflowHttpExecutionAuthority::denied);
        if (!latest.id().equals(binding.attemptId()) || !binding.fence().equals(latest.fencingToken())
                || latest.status() != WorkflowNodeAttemptStatus.WAITING_SIGNAL
                || !binding.correlation().equals(latest.result().get("correlationKey"))
                || !WorkflowHttpNode.ownedSignalType().equals(latest.result().get("signalType"))
                || !subscription.owned() || !binding.subscriptionId().equals(subscription.id()) || !"WAITING".equals(subscription.status())
                || !WorkflowHttpNode.ownedSignalType().equals(subscription.signalType())
                || !binding.correlation().equals(subscription.correlationKey())
                || !key.appId().equals(subscription.sourceAppId()) || !key.tenantId().equals(subscription.tenantId())
                || !instance.instanceId().equals(subscription.workflowInstanceId()) || !run.id().equals(subscription.nodeRunId())) {
            throw denied();
        }
        var identity = identity(instance);
        if (identity.principalType() != current.requestedBy().actorType()
                || !identity.principalId().equals(current.requestedBy().actorId())) {
            throw denied();
        }
        var requester = restore(identity);
        var node = releases.loadForInstance(instance).template().nodes().stream()
                .filter(definition -> definition.nodeKey().equals(run.nodeKey()) && definition.nodeType() == WorkflowNodeType.HTTP)
                .findFirst().orElseThrow(WorkflowHttpExecutionAuthority::denied);
        var config = WorkflowHttpRequest.parse(node.config());
        var request = config.resolve(run.inputRefs());
        if (!binding.profileId().equals(request.profileId()) || !binding.requestDigest().equals(WorkflowHttpRequest.digest(request))) {
            throw denied();
        }
        var profile = profile(requester, config, lockProfile);
        if (profile.versionNo() != binding.profileVersion()) { throw denied(); }
        profile.validateTarget(request.path(), request.method(), request.headers());
        return new Execution(binding, request, requester, profile);
    }

    AgentRunIdentitySnapshot identity(WorkflowInstance instance) {
        return authorities.find(instance.tenantId(), instance.sourceAppId(), instance.instanceId())
                .orElseThrow(WorkflowHttpExecutionAuthority::denied).identitySnapshot();
    }

    SecurityContext restore(AgentRunIdentitySnapshot identity) {
        if (identity.principalType() != PrincipalType.SYS_USER || identity.authenticationMethod() != AuthenticationMethod.BEARER) {
            throw denied();
        }
        var user = users.restore(new CredentialScope(identity.sourceAppId(), identity.tenantId()),
                identity.principalId(), identity.sessionId(), "workflow:run:start", PROFILE_USE, MATERIAL_USE);
        if (!user.hasDataScope("workflow:run", DataScopeType.ALL)
                || !user.hasDataScope(PROFILE_RESOURCE, DataScopeType.ALL)) {
            throw denied();
        }
        return user;
    }

    HttpEndpointProfile profile(SecurityContext context, WorkflowHttpRequest request, boolean lock) {
        var profile = profileById(context, request.profileId(), lock);
        request.validateProfile(profile);
        return profile;
    }

    HttpEndpointProfile profileById(SecurityContext context, Long profileId, boolean lock) {
        var found = lock ? profiles.findByIdForUpdate(context.appId(), context.tenantId(), profileId)
                : profiles.findById(context.appId(), context.tenantId(), profileId);
        return found.filter(value -> value.appId().equals(context.appId()) && value.tenantId().equals(context.tenantId())
                && value.id().equals(profileId)).orElseThrow(WorkflowHttpExecutionAuthority::denied);
    }

    static void requireBoundJob(WorkflowHttpJobStore.Binding binding, AsyncJob job) {
        if (job.executionScope() != ExecutionScope.APP || !binding.key().equals(key(job))
                || !WorkflowHttpJobHandler.JOB_TYPE.equals(job.jobType()) || !WorkflowHttpNode.BIZ_TYPE.equals(job.bizType())
                || !binding.attemptId().toString().equals(job.bizId()) || !binding.correlation().equals(job.idempotencyKey())
                || !job.payload().equals(Map.of("profileId", binding.profileId().toString()))
                || !Objects.equals(binding.deadline(), job.timeoutAt()) || job.maxAttempts() != 1
                || job.triggerMode() != AsyncJobTriggerMode.THREAD || job.retryOnTimeout()) {
            throw denied();
        }
    }

    static WorkflowHttpJobStore.Key key(AsyncJob job) {
        return new WorkflowHttpJobStore.Key(job.sourceAppId(), job.tenantId(), job.jobId());
    }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "WORKFLOW_HTTP_EXECUTION_DENIED");
    }
}
