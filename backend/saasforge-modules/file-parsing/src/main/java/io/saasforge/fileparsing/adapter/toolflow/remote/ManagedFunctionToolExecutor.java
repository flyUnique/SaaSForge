package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionNativeCall;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** The Flow references the actual native preparation; only Managed Function owns dispatch and late callbacks. */
public final class ManagedFunctionToolExecutor implements NativeCallOperation {
    private final FileParseFlowNodeLease lease;
    private final FileParseRemoteToolSourceSnapshot snapshot;
    private final ManagedFunctionTargetSnapshot target;
    private final AsyncJobRequester requester;
    private final ManagedFunctionNativeInvocationRepository repository;
    private final ManagedFunctionNativeInvocationService service;
    private final FileParseToolEnvelopeCodec codec;
    private final Runnable current;
    private final Function<FileParseToolInvocation.Identity,Map<String,Object>> payload;
    private final Function<Long,URI> callback;
    private final Function<FileParseRemoteToolSourceSnapshot,List<io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort.Reservation>> reservations;
    public ManagedFunctionToolExecutor(FileParseFlowNodeLease lease,FileParseRemoteToolSourceSnapshot snapshot,ManagedFunctionTargetSnapshot target,
            AsyncJobRequester requester,ManagedFunctionNativeInvocationRepository repository,ManagedFunctionNativeInvocationService service,
            FileParseToolEnvelopeCodec codec,Runnable current,Function<FileParseToolInvocation.Identity,Map<String,Object>> payload,Function<Long,URI> callback) {
        this(lease,snapshot,target,requester,repository,service,codec,current,payload,callback,FileParseRemoteToolSourceSnapshot::reservations);
    }
    public ManagedFunctionToolExecutor(FileParseFlowNodeLease lease,FileParseRemoteToolSourceSnapshot snapshot,ManagedFunctionTargetSnapshot target,
            AsyncJobRequester requester,ManagedFunctionNativeInvocationRepository repository,ManagedFunctionNativeInvocationService service,
            FileParseToolEnvelopeCodec codec,Runnable current,Function<FileParseToolInvocation.Identity,Map<String,Object>> payload,Function<Long,URI> callback,
            Function<FileParseRemoteToolSourceSnapshot,List<io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort.Reservation>> reservations) {
        this.reservations=Objects.requireNonNull(reservations);
        this.lease=Objects.requireNonNull(lease); this.snapshot=Objects.requireNonNull(snapshot); this.target=Objects.requireNonNull(target);
        this.requester=Objects.requireNonNull(requester); this.repository=Objects.requireNonNull(repository); this.service=Objects.requireNonNull(service);
        this.codec=Objects.requireNonNull(codec); this.current=Objects.requireNonNull(current); this.payload=Objects.requireNonNull(payload); this.callback=Objects.requireNonNull(callback);
    }
    @Override public String nativeKind() { return ManagedFunctionToolSource.KIND; }
    @Override public PortGrant requiredGrant() { return PortGrant.REMOTE_TOOL; }
    @Override public Preparation prepare(String identity,NativeCallPlan plan) {
        snapshot.requireLease(lease);
        require(snapshot.plan().equals(plan) && plan.nativeKind().equals(nativeKind()) && plan.inputDigest().equals(lease.authority().inputDigest())
                && !plan.deadline().isAfter(lease.authority().leaseUntil()),"REMOTE_TOOL_NATIVE_SOURCE_DRIFT"); current.run();
        var original=snapshot.reserveOutputs(reservations);
        current.run();
        var scope=lease.node().run().scope(); var saved=repository.prepare(new ManagedFunctionNativeCall(scope.tenantId(),scope.sourceAppId(),identity,
                lease.authority().childJobId(),lease.authority().childJobAttempt(),requester,lease.executionRef(),plan.targetCode(),target,plan.inputDigest(),plan.targetBindingDigest(),
                JsonContractSupport.strictMapper().valueToTree(original),snapshot.issuedAt(),plan.deadline()));
        var reference=new NativeReference(nativeKind(),saved.fact().id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
        required(reference,plan); return new Preparation(reference,saved.firstPreparation());
    }
    @Override public void verify(NativeReference reference,String identity,NativeCallPlan plan) {
        require(required(reference,plan).call().callIdentity().equals(identity),"REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
    }
    @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan plan) {
        var fact=required(reference,plan);
        if(fact.state()!=ManagedFunctionNativeInvocationRepository.State.RESERVED) return outcome(fact,reference,codec);
        require(reference.use()==NativeUse.DISPATCH && fact.call().jobId().equals(lease.authority().childJobId())
                && fact.call().jobAttempt()==lease.authority().childJobAttempt() && fact.call().executionReference().equals(lease.executionRef()),"REMOTE_TOOL_NATIVE_DISPATCH_ORIGIN_REQUIRED");
        current.run(); var writeback=target.invocationMode()==InvocationMode.ASYNC?service.writeback(fact,callback.apply(fact.id())):null;
        var returned=service.dispatch(fact,() -> { var body=payload.apply(ManagedFunctionToolSource.snapshot(fact).identity(fact.call().callIdentity(),reference)); current.run(); return body; },writeback);
        return outcome(returned,reference,codec);
    }
    @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan plan) { return outcome(required(reference,plan),reference,codec); }
    private ManagedFunctionNativeInvocationRepository.Fact required(NativeReference reference,NativeCallPlan plan) {
        var scope=lease.node().run().scope();var fact=repository.find(scope.tenantId(),scope.sourceAppId(),reference.id())
                .orElseThrow(() -> new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_MISSING"));
        require(reference.kind().equals(nativeKind()) && reference.slot().equals(plan.slot()) && reference.targetBindingDigest().equals(plan.targetBindingDigest())
                && fact.call().target().equals(target),"REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
        ManagedFunctionToolSource.snapshot(fact).requireReadableBy(snapshot,lease,plan);return fact;
    }
    public static NativeCallOutcome outcome(ManagedFunctionNativeInvocationRepository.Fact fact,NativeReference reference,FileParseToolEnvelopeCodec codec) {
        if(fact.state()==ManagedFunctionNativeInvocationRepository.State.KNOWN_FAILED) return new NativeCallOutcome.KnownFailure(reference,
                new FileParseToolResult.Failure(Boolean.TRUE.equals(fact.failureRetryable())?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,fact.failureCode(),Set.of(),List.of()));
        // Validate original authority independently of the returned protocol body.
        ManagedFunctionToolSource.snapshot(fact);
        try {
            var stored=ManagedFunctionToolSource.stored(fact,codec);
            return FileParseRemoteToolOutcomes.accept(stored,VerifiedRemoteExecution.Producer.MANAGED_FUNCTION,reference);
        } catch(IllegalArgumentException invalidReturn) {
            if(fact.state()!=ManagedFunctionNativeInvocationRepository.State.RETURNED) throw invalidReturn;
            return new NativeCallOutcome.KnownFailure(reference,new FileParseToolResult.Failure(
                    FileParseToolResult.FailureKind.HARD,"FLOW_REMOTE_TOOL_OUTPUT_INVALID",Set.of(),List.of()));
        }
    }
    private static void require(boolean value,String code) { if(!value) throw new IllegalArgumentException(code); }
}
