package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import tools.jackson.databind.json.JsonMapper;

/** Exact source/route adapter; the OCR module owns raw return and provider dispatch. */
public final class NativeOcrCall implements NativeCallOperation {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FileParseFlowNodeLease lease;
    private final OcrNativeRecognitionCall.Source source;
    private final OcrNativeRecognitionCall.Target target;
    private final AsyncJobRequester requestedBy;
    private final OcrNativeRecognitionRepository repository;
    private final NativeOcrRecognitionService service;
    private final Runnable currentAuthority;
    private final Supplier<SynchronousOcrCommand> command;
    public NativeOcrCall(FileParseFlowNodeLease lease,OcrNativeRecognitionCall.Source source,OcrNativeRecognitionCall.Target target,
            AsyncJobRequester requestedBy,OcrNativeRecognitionRepository repository,NativeOcrRecognitionService service,
            Runnable currentAuthority,Supplier<SynchronousOcrCommand> command) {
        this.lease=Objects.requireNonNull(lease);this.source=Objects.requireNonNull(source);this.target=Objects.requireNonNull(target);
        this.requestedBy=Objects.requireNonNull(requestedBy);this.repository=Objects.requireNonNull(repository);this.service=Objects.requireNonNull(service);
        this.currentAuthority=Objects.requireNonNull(currentAuthority);this.command=Objects.requireNonNull(command);
        require(lease.node().run().scope().sourceAppId().equals(target.executionProfile().sourceAppId()),"FLOW_NATIVE_OCR_BINDING_DRIFT");
    }
    @Override public String nativeKind() {return "OCR_RECOGNITION";}
    @Override public PortGrant requiredGrant() {return PortGrant.OCR;}
    @Override public Preparation prepare(String identity,NativeCallPlan plan) {
        validate(plan);currentAuthority.run();var scope=lease.node().run().scope();
        var call=new OcrNativeRecognitionCall(scope.tenantId(),scope.sourceAppId(),identity,plan.inputDigest(),plan.deadline(),
                new OcrNativeRecognitionCall.Origin(lease.authority().childJobId(),lease.authority().childJobAttempt(),lease.executionRef(),requestedBy),source,target);
        var saved=repository.prepare(call);return new Preparation(reference(saved.fact(),plan,NativeUse.DISPATCH),saved.firstPreparation());
    }
    @Override public void verify(NativeReference reference,String identity,NativeCallPlan plan) {
        var fact=required(reference,plan);require(fact.call().callIdentity().equals(identity),"FLOW_NATIVE_OCR_BINDING_DRIFT");
    }
    @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan plan) {
        var fact=required(reference,plan);
        if(fact.state()!=OcrNativeRecognitionRepository.State.RESERVED)return outcome(fact,reference);
        require(reference.use()==NativeUse.DISPATCH && fact.call().origin().jobId().equals(lease.authority().childJobId())
                && fact.call().origin().jobAttempt()==lease.authority().childJobAttempt() && fact.call().origin().executionReference().equals(lease.executionRef()),"FLOW_NATIVE_OCR_DISPATCH_ORIGIN_REQUIRED");
        currentAuthority.run();
        var result=service.dispatch(fact,() -> {var prepared=command.get();currentAuthority.run();return prepared;});
        return outcome(result,reference);
    }
    @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan plan) {return outcome(required(reference,plan),reference);}
    private OcrNativeRecognitionRepository.Fact required(NativeReference reference,NativeCallPlan plan) {
        validate(plan);var scope=lease.node().run().scope();var fact=repository.find(scope.tenantId(),scope.sourceAppId(),reference.id()).orElseThrow(() -> new IllegalArgumentException("FLOW_NATIVE_OCR_SOURCE_MISSING"));
        require(reference.kind().equals(nativeKind()) && reference.slot().equals(plan.slot()) && reference.targetBindingDigest().equals(plan.targetBindingDigest())
                && fact.call().inputDigest().equals(plan.inputDigest()) && fact.call().deadline().equals(plan.deadline())
                && fact.call().source().equals(source) && fact.call().target().equals(target),"FLOW_NATIVE_OCR_BINDING_DRIFT");return fact;
    }
    private void validate(NativeCallPlan plan) {
        require(plan.nativeKind().equals(nativeKind()) && plan.targetCode().equals(target.executionProfile().code()) && plan.targetVersion().equals(target.executionProfile().version())
                && plan.targetBindingDigest().equals(target.bindingDigest()) && plan.inputDigest().equals(lease.authority().inputDigest())
                && !plan.deadline().isAfter(lease.authority().leaseUntil()),"FLOW_NATIVE_OCR_BINDING_DRIFT");
    }
    public static NativeCallOutcome outcome(OcrNativeRecognitionRepository.Fact fact,NativeReference reference) {
        return switch(fact.state()) {
            case RETURNED -> new NativeCallOutcome.KnownReturned(reference,JSON.valueToTree(Map.of("recognitionId",fact.id().toString(),"resultDigest",fact.resultDigest(),"quality",fact.quality(),"textLength",OcrNativeQualitySource.textLength(fact.result()))));
            case KNOWN_FAILED -> new NativeCallOutcome.KnownFailure(reference,new FileParseToolResult.Failure(
                    Boolean.TRUE.equals(fact.failureRetryable())?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,fact.failureCode(),Set.of(),List.of()));
            case RESERVED,DISPATCHED,UNKNOWN -> new NativeCallOutcome.Unknown(reference,"OCR_NATIVE_OUTCOME_UNCONFIRMED");
        };
    }
    private static NativeReference reference(OcrNativeRecognitionRepository.Fact fact,NativeCallPlan plan,NativeUse use) {
        return new NativeReference("OCR_RECOGNITION",fact.id(),use,plan.slot(),plan.targetBindingDigest());
    }
    private static void require(boolean valid,String code) {if(!valid)throw new IllegalArgumentException(code);}
}
