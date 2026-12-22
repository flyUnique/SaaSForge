package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Objects;

/** Metadata-only original OCR source inspection, including inactive production or Golden owners. */
public final class OcrNativeInspection implements FileParseOwnedNativeInspection {
    private final OcrNativeRecognitionRepository repository;
    private final FileParseResourceAdmission resources;
    public OcrNativeInspection(OcrNativeRecognitionRepository repository,FileParseResourceAdmission resources) {
        this.repository=Objects.requireNonNull(repository);this.resources=Objects.requireNonNull(resources);
    }
    @Override public String nativeKind() {return "OCR_RECOGNITION";}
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
        if(!reference.kind().equals(nativeKind()))return new NativeCallOutcome.Unknown(reference,"NATIVE_OCR_SOURCE_UNAVAILABLE");
        var found=repository.find(scope.tenantId(),scope.sourceAppId(),reference.id());
        if(found.isEmpty())return new NativeCallOutcome.Unknown(reference,"NATIVE_OCR_SOURCE_UNAVAILABLE");
        var fact=found.orElseThrow();var call=fact.call();var target=call.target();
        if(!call.callIdentity().equals(preparation.callIdentity()) || !call.inputDigest().equals(plan.inputDigest()) || !call.deadline().equals(plan.deadline())
                || !target.executionProfile().code().equals(plan.targetCode()) || !target.executionProfile().version().equals(plan.targetVersion())
                || !target.bindingDigest().equals(plan.targetBindingDigest()) || !reference.slot().equals(plan.slot())
                || !reference.targetBindingDigest().equals(plan.targetBindingDigest()))throw new IllegalArgumentException("NATIVE_OCR_SOURCE_BINDING_DRIFT");
        return NativeOcrCall.outcome(fact,reference);
    }
}
