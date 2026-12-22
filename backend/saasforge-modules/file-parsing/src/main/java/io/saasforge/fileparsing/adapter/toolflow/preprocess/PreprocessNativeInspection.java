package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import java.util.Objects;

/** Reads original native metadata even after cancellation, without accepting an output or opening a File. */
public final class PreprocessNativeInspection implements FileParseOwnedNativeInspection {
    private final FileParseFlowPreprocessRepository repository;
    private final FileParseResourceAdmission resources;
    public PreprocessNativeInspection(FileParseFlowPreprocessRepository repository,FileParseResourceAdmission resources) {
        this.repository=Objects.requireNonNull(repository);this.resources=Objects.requireNonNull(resources);
    }
    @Override public String nativeKind() {return "PREPROCESS_UNIT";}
    @Override public NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var result=readOnly(candidate,preparation);var owner=candidate.run().owner();
        if(!(result instanceof NativeCallOutcome.Unknown)) {
            Long requestId=owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
            resources.confirmOwnedNativeOutcome(owner.scope().tenantId(),owner.scope().sourceAppId(),FileParseResourceContext.OwnerType.REQUEST,requestId,preparation.plan(),result);
        }
        return result;
    }
    @Override public NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var owner=candidate.run().owner();var ref=preparation.reference();var call=preparation.plan();
        if(!ref.kind().equals(nativeKind()) || owner instanceof FileParseFlowOwner.DebugOwner)
            return new NativeCallOutcome.Unknown(ref,"NATIVE_PREPROCESS_OWNER_UNAVAILABLE");
        Long requestId=owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
        var scope=new FileParseExecutionScope(owner.scope().tenantId(),owner.scope().sourceAppId(),requestId);
        var found=repository.find(scope,ref.id());
        if(found.isEmpty())return new NativeCallOutcome.Unknown(ref,"NATIVE_PREPROCESS_SOURCE_UNAVAILABLE");
        var fact=found.orElseThrow();
        if(!fact.producer().run().runId().equals(candidate.run().id()) || !fact.producer().nodeId().equals(candidate.node().id())
                || !fact.callPlan().equals(call) || !fact.callIdentity().equals(preparation.callIdentity())
                || !ref.slot().equals(call.slot()) || !ref.targetBindingDigest().equals(call.targetBindingDigest()))
            throw new IllegalArgumentException("NATIVE_PREPROCESS_SOURCE_BINDING_DRIFT");
        return NativePreprocessCall.outcome(fact,ref);
    }
}
