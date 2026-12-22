package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeQualitySource;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Objects;

/** Exact OCR source facts remain authoritative after cancellation or Flow reuse. No provider/File IO or quota write. */
public final class OcrNativeQualitySource implements FileParseFlowNativeQualitySource {
    private final OcrNativeRecognitionRepository repository;
    public OcrNativeQualitySource(OcrNativeRecognitionRepository repository) {this.repository=Objects.requireNonNull(repository);}
    @Override public String nativeKind() {return "OCR_RECOGNITION";}
    @Override public NativeMetrics observe(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation,NativeCallOutcome.KnownReturned known) {
        var scope=candidate.run().owner().scope();
        var fact=repository.find(scope.tenantId(),scope.sourceAppId(),preparation.reference().id())
                .orElseThrow(()->new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_UNAVAILABLE"));
        var call=fact.call();var plan=preparation.plan();
        if(!nativeKind().equals(preparation.reference().kind()) || !known.reference().equals(preparation.reference())
                || !fact.id().equals(preparation.reference().id()) || !scope.tenantId().equals(call.tenantId()) || !scope.sourceAppId().equals(call.sourceAppId())
                || !call.callIdentity().equals(preparation.callIdentity()) || !call.inputDigest().equals(plan.inputDigest())
                || !call.target().bindingDigest().equals(plan.targetBindingDigest()) || !call.deadline().equals(plan.deadline())
                || fact.state()!=OcrNativeRecognitionRepository.State.RETURNED || fact.result()==null || fact.quality()==null
                || !NativeOcrCall.outcome(fact,preparation.reference()).equals(known))
            throw new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_DRIFT");
        return new NativeMetrics(textLength(fact.result()),fact.quality().meanConfidence());
    }
    static int textLength(io.saasforge.ocr.domain.OcrProviderResult result) {
        int length=0;
        if(!result.textBlocks().isEmpty()) {
            for(var block:result.textBlocks()) if(block.text()!=null)length=Math.addExact(length,block.text().length());
        } else {
            for(var field:result.fields()) if(field.value()!=null)length=Math.addExact(length,field.value().length());
        }
        return length;
    }
}
