package io.saasforge.app.workflow.http;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.error.ApplicationException;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import io.saasforge.workflow.port.graph.WorkflowOwnedSignalWait;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

final class WorkflowHttpNode implements WorkflowNodeExecutorResolver, WorkflowOwnedSignalWait {
    static final String BIZ_TYPE = "workflow_node_attempt";
    private static final String SIGNAL_TYPE = "owned:" + WorkflowHttpJobHandler.JOB_TYPE;

    private final AsyncJobService jobs;
    private final WorkflowHttpJobStore bindings;
    private final WorkflowHttpExecutionAuthority authority;

    WorkflowHttpNode(AsyncJobService jobs, WorkflowHttpJobStore bindings,
            WorkflowHttpExecutionAuthority authority) {
        this.jobs = jobs;
        this.bindings = bindings;
        this.authority = authority;
    }

    @Override public String signalType() { return SIGNAL_TYPE; }
    @Override public WorkflowNodeType nodeType() { return WorkflowNodeType.HTTP; }

    @Override
    public Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node) {
        if (node.nodeType() != nodeType()) { return Optional.empty(); }
        WorkflowHttpRequest.parse(node.config());
        return Optional.of(context -> new WorkflowNodeExecutionResult.WaitingSignal(signalType(),
                correlation(context.workflowInstanceId(), context.nodeRunId(), context.attemptId(), context.fencingToken()),
                Map.of(), null));
    }

    @Override
    public Refusal expired() {
        return new Refusal(WorkflowHttpJobHandler.NOT_SENT, Map.of("outcome", WorkflowHttpJobHandler.NOT_SENT));
    }

    @Override
    public Admission prepare(WorkflowInstance instance, WorkflowNodeRun run, WorkflowNodeAttempt attempt,
            WorkflowNodeTemplate definition) {
        var identity = authority.identity(instance);
        var configuration = WorkflowHttpRequest.parse(definition.config());
        Long profileVersion = null;
        String requestDigest = null;
        try {
            var requester = authority.restore(identity);
            var profile = authority.profile(requester, configuration, false);
            var request = configuration.resolve(run.inputRefs());
            profile.validateTarget(request.path(), request.method(), request.headers());
            requestDigest = WorkflowHttpRequest.digest(request);
            profileVersion = profile.versionNo();
        } catch (ApplicationException | IllegalArgumentException | ArithmeticException | RefreshSessionException denied) {
            // Preserve the accepted wait and a durable known refusal without asking the worker to resolve a new target.
        }
        var requestIdentity = new RequestIdentity(configuration.profileId(), profileVersion, requestDigest);
        var requester = new AsyncJobRequester(identity.principalType(), identity.principalId());
        return new Admission(Duration.ofSeconds(configuration.timeoutSeconds()), (subscription, deadline) ->
                accept(instance, run, attempt, subscription, deadline, requestIdentity, requester));
    }

    private Optional<Refusal> accept(WorkflowInstance instance, WorkflowNodeRun run, WorkflowNodeAttempt attempt,
            WorkflowSignalSubscription subscription, Instant deadline, RequestIdentity request, AsyncJobRequester requester) {
        String key = correlation(instance.instanceId(), run.id(), attempt.id(), attempt.fencingToken());
        if (!subscription.owned() || !subscription.correlationKey().equals(key)) {
            throw new IllegalStateException("Workflow HTTP wait identity mismatch");
        }
        var job = jobs.trySubmitOrGetWithDeadline(new SubmitAsyncJobCommand(instance.tenantId(), instance.sourceAppId(),
                WorkflowHttpJobHandler.JOB_TYPE, BIZ_TYPE, attempt.id().toString(), Map.of("profileId", request.profileId().toString()),
                1, key, AsyncJobTriggerMode.THREAD, 0, null), requester, deadline).orElse(null);
        if (job == null) { return Optional.of(expired()); }
        bindings.insert(new WorkflowHttpJobStore.Binding(WorkflowHttpExecutionAuthority.key(job), instance.instanceId(),
                run.id(), attempt.id(), attempt.fencingToken(), subscription.id(), request.profileId(),
                request.profileVersion(), request.digest(), deadline, null, null, null));
        return Optional.empty();
    }

    private record RequestIdentity(Long profileId, Long profileVersion, String digest) { }

    static String correlation(Long instanceId, Long nodeRunId, Long attemptId, Long fence) {
        return "workflow-http:%d:%d:%d:%d".formatted(instanceId, nodeRunId, attemptId, fence);
    }

    static String ownedSignalType() { return SIGNAL_TYPE; }
}
