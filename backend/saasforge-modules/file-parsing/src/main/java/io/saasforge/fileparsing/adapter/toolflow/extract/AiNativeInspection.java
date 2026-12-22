package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import java.util.Objects;

/** Reads the AI native return, without inferring effect outcome from the ordinary invocation status. */
public final class AiNativeInspection implements FileParseOwnedNativeInspection {
    private final AiNativeModelRepository repository;
    private final FileParseResourceAdmission resources;
    public AiNativeInspection(AiNativeModelRepository repository,FileParseResourceAdmission resources) {
        this.repository=Objects.requireNonNull(repository);this.resources=Objects.requireNonNull(resources);
    }
    @Override public String nativeKind() {return "AI_INVOCATION";}
    @Override public NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var result=readOnly(candidate,preparation);var owner=candidate.run().owner();var scope=owner.scope();
        if(!(result instanceof NativeCallOutcome.Unknown)) {
            Long ownerId=owner instanceof FileParseFlowOwner.DebugOwner debug?debug.runId():owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
            resources.confirmOwnedNativeOutcome(scope.tenantId(),scope.sourceAppId(),owner instanceof FileParseFlowOwner.DebugOwner?FileParseResourceContext.OwnerType.DEBUG_RUN:FileParseResourceContext.OwnerType.REQUEST,ownerId,preparation.plan(),result);
        }
        return result;
    }
    @Override public NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var owner=candidate.run().owner();var scope=owner.scope();var reference=preparation.reference();var plan=preparation.plan();
        if(!reference.kind().equals(nativeKind()))return new NativeCallOutcome.Unknown(reference,"NATIVE_AI_SOURCE_UNAVAILABLE");
        var found=repository.find(scope.tenantId(),scope.sourceAppId(),reference.id());
        if(found.isEmpty())return new NativeCallOutcome.Unknown(reference,"NATIVE_AI_SOURCE_UNAVAILABLE");
        var fact=found.orElseThrow();var call=fact.call();var target=call.target();
        if(!call.callIdentity().equals(preparation.callIdentity()) || !call.inputDigest().equals(plan.inputDigest()) || !call.deadline().equals(plan.deadline())
                || !target.profile().code().equals(plan.targetCode()) || !target.profileVersion().equals(plan.targetVersion())
                || !target.bindingDigest().equals(plan.targetBindingDigest()) || !reference.slot().equals(plan.slot())
                || !reference.targetBindingDigest().equals(plan.targetBindingDigest()))throw new IllegalArgumentException("NATIVE_AI_SOURCE_BINDING_DRIFT");
        return NativeAiCall.outcome(fact,reference);
    }
}
