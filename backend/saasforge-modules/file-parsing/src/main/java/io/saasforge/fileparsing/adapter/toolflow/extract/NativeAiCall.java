package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** Exact AI-owned source adapter; all transport regeneration and raw retention precede local extraction. */
public final class NativeAiCall implements NativeCallOperation {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FileParseFlowNodeLease lease;
    private final AiNativeModelCall.Target target;
    private final AiModelRequest request;
    private final List<AiNativeModelCall.Media> media;
    private final AsyncJobRequester requestedBy;
    private final AiNativeModelRepository repository;
    private final NativeAiModelTurnService service;
    private final Runnable authority;
    private final NativeAiModelTurnService.MediaResolver resolver;
    public NativeAiCall(FileParseFlowNodeLease lease,AiNativeModelCall.Target target,AiModelRequest request,List<AiNativeModelCall.Media> media,
            AsyncJobRequester requestedBy,AiNativeModelRepository repository,NativeAiModelTurnService service,Runnable authority,NativeAiModelTurnService.MediaResolver resolver) {
        this.lease=Objects.requireNonNull(lease);this.target=Objects.requireNonNull(target);this.request=Objects.requireNonNull(request);this.media=List.copyOf(media);
        this.requestedBy=Objects.requireNonNull(requestedBy);this.repository=Objects.requireNonNull(repository);this.service=Objects.requireNonNull(service);
        this.authority=Objects.requireNonNull(authority);this.resolver=Objects.requireNonNull(resolver);
    }
    @Override public String nativeKind() {return "AI_INVOCATION";}
    @Override public PortGrant requiredGrant() {return PortGrant.AI;}
    @Override public Preparation prepare(String identity,NativeCallPlan plan) {
        validate(plan);authority.run();var scope=lease.node().run().scope();
        var call=new AiNativeModelCall(scope.tenantId(),scope.sourceAppId(),identity,plan.inputDigest(),AiNativeModelCall.requestDigest(request),plan.deadline(),
                new AiNativeModelCall.Origin(lease.authority().childJobId(),lease.authority().childJobAttempt(),lease.executionRef(),requestedBy),target,media);
        var saved=repository.prepare(call,request);
        return new Preparation(new NativeReference(nativeKind(),saved.fact().id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest()),saved.firstPreparation());
    }
    @Override public void verify(NativeReference reference,String identity,NativeCallPlan plan) {
        var fact=required(reference,plan);require(fact.call().callIdentity().equals(identity),"FLOW_NATIVE_AI_BINDING_DRIFT");
    }
    @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan plan) {
        var fact=required(reference,plan);if(fact.state()!=AiNativeModelRepository.State.RESERVED)return outcome(fact,reference);
        require(reference.use()==NativeUse.DISPATCH && fact.call().origin().jobId().equals(lease.authority().childJobId())
                && fact.call().origin().jobAttempt()==lease.authority().childJobAttempt() && fact.call().origin().executionReference().equals(lease.executionRef()),"FLOW_NATIVE_AI_DISPATCH_ORIGIN_REQUIRED");
        authority.run();return outcome(service.dispatch(fact,resolver,authority),reference);
    }
    @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan plan) {return outcome(required(reference,plan),reference);}
    private AiNativeModelRepository.Fact required(NativeReference reference,NativeCallPlan plan) {
        validate(plan);var scope=lease.node().run().scope();var fact=repository.find(scope.tenantId(),scope.sourceAppId(),reference.id()).orElseThrow(() -> new IllegalArgumentException("FLOW_NATIVE_AI_SOURCE_MISSING"));
        require(reference.kind().equals(nativeKind()) && reference.slot().equals(plan.slot()) && reference.targetBindingDigest().equals(plan.targetBindingDigest())
                && fact.call().inputDigest().equals(plan.inputDigest()) && fact.call().deadline().equals(plan.deadline()) && fact.call().target().equals(target)
                && fact.call().media().equals(media) && fact.call().requestDigest().equals(AiNativeModelCall.requestDigest(request)),"FLOW_NATIVE_AI_BINDING_DRIFT");return fact;
    }
    private void validate(NativeCallPlan plan) {
        require(plan.nativeKind().equals(nativeKind()) && plan.targetCode().equals(target.profile().code()) && plan.targetVersion().equals(target.profileVersion())
                && plan.targetBindingDigest().equals(target.bindingDigest()) && plan.inputDigest().equals(lease.authority().inputDigest())
                && !plan.deadline().isAfter(lease.authority().leaseUntil()),"FLOW_NATIVE_AI_BINDING_DRIFT");
    }
    public static NativeCallOutcome outcome(AiNativeModelRepository.Fact fact,NativeReference reference) {
        return switch(fact.state()) {
            case RETURNED -> new NativeCallOutcome.KnownReturned(reference,JSON.valueToTree(Map.of("invocationId",fact.id().toString(),"resultDigest",fact.resultDigest(),
                    "promptTokens",fact.result().promptTokens(),"completionTokens",fact.result().completionTokens(),"stopReason",fact.result().stopReason().name())));
            case KNOWN_FAILED -> new NativeCallOutcome.KnownFailure(reference,new FileParseToolResult.Failure(
                    Boolean.TRUE.equals(fact.failureRetryable())?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,fact.failureCode(),Set.of(),List.of()));
            case RESERVED,DISPATCHED,UNKNOWN -> new NativeCallOutcome.Unknown(reference,"AI_NATIVE_OUTCOME_UNCONFIRMED");
        };
    }
    private static void require(boolean valid,String code) {if(!valid)throw new IllegalArgumentException(code);}
}
