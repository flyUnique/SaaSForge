package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.util.Objects;
import java.util.Optional;

/** Reads only actual Managed Function facts; never dispatches, changes caller state or publishes output Files. */
public final class ManagedFunctionToolSource implements FileParseRemoteToolSourcePort.ProducerSource {
    public static final String KIND="MANAGED_FUNCTION_INVOCATION";
    private final ManagedFunctionNativeInvocationRepository repository;
    private final FileParseToolEnvelopeCodec codec;
    public ManagedFunctionToolSource(ManagedFunctionNativeInvocationRepository repository,FileParseToolEnvelopeCodec codec) {
        this.repository=Objects.requireNonNull(repository); this.codec=Objects.requireNonNull(codec);
    }
    @Override public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.MANAGED_FUNCTION; }
    @Override public Optional<Stored> find(VerifiedRemoteExecution execution) {
        if(execution.producer()!=VerifiedRemoteExecution.Producer.MANAGED_FUNCTION) return Optional.empty();
        return repository.find(execution.scope().tenantId(),execution.scope().sourceAppId(),execution.nativeId())
                .filter(fact -> fact.state()!=ManagedFunctionNativeInvocationRepository.State.KNOWN_FAILED).map(fact -> stored(fact,codec));
    }
    public static FileParseRemoteToolSourceSnapshot snapshot(ManagedFunctionNativeInvocationRepository.Fact fact) {
        var source=JsonContractSupport.readContract(fact.call().sourceSnapshot(),FileParseRemoteToolSourceSnapshot.class);
        var c=source.coordinates(); var call=fact.call(); var plan=source.plan();
        if(!KIND.equals(plan.nativeKind()) || !c.owner().scope().tenantId().equals(call.tenantId()) || !c.owner().scope().sourceAppId().equals(call.sourceAppId())
                || !c.jobId().equals(call.jobId()) || c.jobAttempt()!=call.jobAttempt() || !plan.inputDigest().equals(call.inputDigest())
                || !plan.targetBindingDigest().equals(call.targetBindingDigest()) || !plan.targetCode().equals(call.functionCode())
                || !plan.targetVersion().equals(call.target().routeConfigVersion()) || !plan.deadline().equals(call.deadline()) || !source.issuedAt().equals(call.issuedAt()))
            throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
        return source;
    }
    public static Stored stored(ManagedFunctionNativeInvocationRepository.Fact fact,FileParseToolEnvelopeCodec codec) {
        var source=snapshot(fact); var plan=source.plan(); var ref=new NativeReference(KIND,fact.id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
        var identity=source.identity(fact.call().callIdentity(),ref);
        if(fact.state()!=ManagedFunctionNativeInvocationRepository.State.RETURNED)
            return new Stored(identity,plan,source.reservations(),new NativeCallOutcome.Unknown(ref,"FUNCTION_NATIVE_OUTCOME_UNCONFIRMED"),null);
        var completion=codec.readToolCompletion(JsonContractSupport.canonicalJson(fact.output()));
        return new Stored(identity,plan,source.reservations(),new NativeCallOutcome.KnownReturned(ref,JsonContractSupport.strictMapper().valueToTree(completion)),completion);
    }
}
