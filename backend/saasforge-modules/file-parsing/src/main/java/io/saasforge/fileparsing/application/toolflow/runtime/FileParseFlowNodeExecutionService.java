package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.security.ExecutionScope;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reads trusted owner facts, prepares declared inputs, claims, then invokes outside DB transactions. */
public final class FileParseFlowNodeExecutionService {
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowNodeRepository nodes;
    private final FileParseFlowAttemptRepository attempts;
    private final FileParseFlowRuntimeRepository runtime;
    private final FileParseFlowPlanResolver plans;
    private final FileParseToolRegistry tools;
    private final FileParseFlowToolInvocationPort invocations;
    private final Clock clock;
    private final FileParseFlowRecoveryPort recovery;
    private final JsonMapper json=JsonMapper.builder().build();
    public FileParseFlowNodeExecutionService(FileParseFlowRunRepository runs,FileParseFlowNodeRepository nodes,FileParseFlowAttemptRepository attempts,
            FileParseFlowRuntimeRepository runtime,FileParseFlowPlanResolver plans,FileParseToolRegistry tools,FileParseFlowToolInvocationPort invocations,Clock clock,FileParseFlowRecoveryPort recovery) {
        this.runs=Objects.requireNonNull(runs);this.nodes=Objects.requireNonNull(nodes);this.attempts=Objects.requireNonNull(attempts);this.runtime=Objects.requireNonNull(runtime);
        this.plans=Objects.requireNonNull(plans);this.tools=Objects.requireNonNull(tools);this.invocations=Objects.requireNonNull(invocations);this.clock=Objects.requireNonNull(clock);
        this.recovery=Objects.requireNonNull(recovery);
    }
    public AsyncJobResult execute(Long tenantId,Long sourceAppId,Long nodeId,AsyncJob actualJob) {
        if(!Objects.equals(tenantId,actualJob.tenantId()) || !Objects.equals(sourceAppId,actualJob.sourceAppId()) || actualJob.executionScope()!=ExecutionScope.APP
                || actualJob.status()!=AsyncJobStatus.RUNNING || actualJob.attempts()<1)return AsyncJobResult.permanentFailure("FLOW_NODE_CONTEXT_INVALID");
        var payload=FileParseFlowNodeJobPayload.parse(actualJob.payload());if(!payload.nodeId().equals(nodeId))return AsyncJobResult.permanentFailure("FLOW_NODE_REFERENCE_INVALID");
        var ref=new FileParseFlowRunRef(new FileParseFlowScope(tenantId,sourceAppId),payload.flowRunId());var nodeRef=new FlowNodeRef(ref,nodeId);
        var saved=runs.find(ref);if(saved.isEmpty())return ignored("OWNER_MISSING");var run=saved.orElseThrow();
        var probe=authority(run,actualJob,run.inputDigest(),run.planDigest(),run.deadline());
        recovery.recover(ref,probe);
        var found=nodes.find(nodeRef);if(found.isEmpty() || !actualJob.jobId().equals(found.orElseThrow().currentJobId()))return ignored("STALE_JOB");
        var node=found.orElseThrow();if(node.state()==FileParseFlowNodeState.SUCCEEDED)return ignored("ALREADY_ACCEPTED");
        if(node.state().terminal() || node.state()==FileParseFlowNodeState.BLOCKED_UNKNOWN)return AsyncJobResult.permanentFailure("FLOW_NODE_NOT_RUNNABLE");
        if(node.nextRunAt()!=null && node.nextRunAt().isAfter(clock.instant())
                && (node.state()==FileParseFlowNodeState.WAITING_RETRY || node.state()==FileParseFlowNodeState.WAITING_RESOURCE))
            return AsyncJobResult.rescheduleAtPreservingRetryBudget(node.nextRunAt(),Map.of("reason","FLOW_NODE_WAIT"));
        boolean claimedAttempt=false;
        try {
            var loaded=runtime.loadForChild(ref,probe);run=loaded.run();var plan=plans.resolve(run).plan();
            if(!plan.digest().equals(run.planDigest()))throw new IllegalArgumentException("FLOW_PLAN_DRIFT");
            var work=new FileParseFlowToolPreparation().resolve(run,plan,loaded.facts(),node);
            if(node.currentAttempt()>=3 || node.currentAttempt()>=work.definition().retry().maxAttempts() && node.reuseDecisionId()==null)
                throw new IllegalArgumentException("FLOW_TOOL_ATTEMPTS_EXHAUSTED");
            var tool=tools.require(work.definition().tool().code(),work.definition().tool().version());var descriptor=tool.descriptor();
            var dependency=plan.tools().stream().filter(d -> d.code().equals(descriptor.code()) && d.version().equals(descriptor.version())).findFirst().orElseThrow(() -> new IllegalArgumentException("FLOW_TOOL_BINDING_MISSING"));
            if(!dependency.implementationDigest().equals(descriptor.implementationDigest()) || !dependency.descriptorDigest().equals(FileParseFlowCompiler.descriptorDigest(descriptor))
                    || !descriptor.allowedStages().contains(run.owner().toolStage()))throw new IllegalArgumentException("FLOW_TOOL_BINDING_DRIFT");
            Instant startedAt=clock.instant();
            Instant leaseUntil=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(startedAt.plusSeconds(descriptor.resourceLimits().timeoutSeconds()));
            if(leaseUntil.isAfter(run.deadline()))leaseUntil=run.deadline();
            Instant reduced=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(invocations.deadline(run,node,tool,work.input(),actualJob,startedAt,leaseUntil));
            if(reduced.isAfter(leaseUntil) || !reduced.isAfter(startedAt))throw new IllegalArgumentException("FLOW_INVOCATION_DEADLINE_INVALID");
            leaseUntil=reduced;
            try(var invocation=invocations.prepare(run,node,tool,work.input(),actualJob,leaseUntil)) {
                var input=invocation.input();new FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(json.valueToTree(input.values()));
                new FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(json.valueToTree(input.parameters()));
                var bounded=FileParseFlowContracts.json(json.valueToTree(input),descriptor.resourceLimits().maximumInputBytes());
                if (!leaseUntil.isAfter(clock.instant())) throw new FileParseResourceWait(clock.instant().plusSeconds(1));
                var authority=authority(run,actualJob,CanonicalJson.sha256Hex(bounded),dependency.descriptorDigest(),leaseUntil);
                var claimed=nodes.claim(nodeRef,authority,clock);if(claimed.isEmpty())return ignored("STALE_CLAIM");
                var lease=claimed.orElseThrow();claimedAttempt=true;FileParseToolResult result;
                try { result=invocation.execute(lease); }
                catch(RuntimeException uncertain) {
                    var actual=attempts.find(lease.node().run(),lease.attemptId()).orElseThrow();
                    var failure=actual.nativeReference()==null?FileParseFlowReducer.hard("FLOW_TOOL_EXECUTION_FAILED"):
                            new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,"FLOW_NATIVE_EFFECT_UNCONFIRMED",java.util.Set.of(),List.of());
                    result=new FileParseToolResult(null,List.of(),List.of(),failure);
                }
                try {
                    Objects.requireNonNull(result, "Tool result is required");
                    if(result.failure()==null) {
                        new FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result.value());
                        FileParseFlowContracts.json(result.value(),Math.min(plan.limits().maximumNodeOutputBytes(),descriptor.resourceLimits().maximumOutputBytes()));
                    } else if(!descriptor.supportedContentFailures().containsAll(result.failure().contentReasons()))
                        throw new IllegalArgumentException("FLOW_CONTENT_FAILURE_UNDECLARED");
                } catch (IllegalArgumentException | NullPointerException invalidOutput) {
                    result = new FileParseToolResult(null,List.of(),List.of(),FileParseFlowReducer.hard("FLOW_TOOL_OUTPUT_INVALID"));
                }
                var accepted=attempts.acceptRetryable(lease,result,plan,descriptor);
                if(accepted.accepted() && accepted.retryAt()!=null)return AsyncJobResult.failureNotBefore(result.failure().code(),accepted.retryAt());
                if(accepted.accepted() && descriptor.effectClass()!=FileParseToolDescriptor.EffectClass.PURE
                        && nodes.find(nodeRef).orElseThrow().state()==FileParseFlowNodeState.BLOCKED_UNKNOWN)return ignored("UNKNOWN");
                return accepted.accepted()?ignored(result.failure()==null?"ACCEPTED":result.failure().kind().name()):ignored("STALE_RESULT");
            }
        } catch(FileParseResourceWait wait) {
            var normalized=wait.withFutureRetry(clock.instant());if(!normalized.nextRunAt().isBefore(run.deadline()))return preparationFailed(nodeRef,probe,"FLOW_DEADLINE_EXCEEDED");
            runtime.waitBeforeClaim(nodeRef,probe,normalized.nextRunAt(),"FLOW_RESOURCE_WAIT");return AsyncJobResult.rescheduleAtPreservingRetryBudget(normalized.nextRunAt(),Map.of("reason","FLOW_RESOURCE_WAIT"));
        } catch(IllegalStateException pending) {
            if(claimedAttempt)return AsyncJobResult.failure("FLOW_NODE_ACCEPTANCE_PENDING");
            if("FLOW_INPUT_EVALUATION_PENDING".equals(pending.getMessage()))return AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusSeconds(1),Map.of("reason","FLOW_INPUT_EVALUATION"));
            return preparationFailed(nodeRef,probe,"FLOW_NODE_PREPARATION_REJECTED");
        } catch(IllegalArgumentException invalid) {
            if(claimedAttempt)return AsyncJobResult.failure("FLOW_NODE_ACCEPTANCE_PENDING");
            return preparationFailed(nodeRef,probe,"FLOW_NODE_CONTRACT_INVALID");
        }
    }
    private AsyncJobResult preparationFailed(FlowNodeRef node,FlowExecutionAuthority authority,String code) {
        try {runtime.failNodePreparation(node,authority,code);}catch(IllegalArgumentException|IllegalStateException stale) {return ignored("STALE_PREPARATION");}
        return AsyncJobResult.permanentFailure(code);
    }
    private FlowExecutionAuthority authority(FileParseFlowRuntimeRecords.FlowRunSnapshot run,AsyncJob job,String input,String tool,Instant until) {
        var window=runs.currentWindow(new FileParseFlowRunRef(run.owner().scope(),run.id()));Long generation=window.supervisionGeneration();
        Integer attempt=window.supervisionAttempt();
        return new FlowExecutionAuthority(run.ownerGeneration(),run.generation(),run.parentJobId(),run.executionWindowNo(),run.deadline(),job.jobId(),job.attempts(),generation,attempt,input,tool,until);
    }
    private static AsyncJobResult ignored(String state) { return AsyncJobResult.success(Map.of("nodeDisposition",state)); }
}
