package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeQualitySource;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.Objects;

/** Local text observations come from the immutable owning native return, independently of graph output. */
public final class PreprocessNativeQualitySource implements FileParseFlowNativeQualitySource {
    private final FileParseFlowPreprocessRepository repository;
    public PreprocessNativeQualitySource(FileParseFlowPreprocessRepository repository) { this.repository=Objects.requireNonNull(repository); }
    @Override public String nativeKind() { return "PREPROCESS_UNIT"; }
    @Override public NativeMetrics observe(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation, NativeCallOutcome.KnownReturned known) {
        var owner=candidate.run().owner();
        if(owner instanceof FileParseFlowOwner.DebugOwner)throw drift();
        Long request=owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
        var scope=new FileParseExecutionScope(owner.scope().tenantId(),owner.scope().sourceAppId(),request);
        var reference=preparation.reference();
        var fact=repository.find(scope,reference.id()).orElseThrow(()->new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_UNAVAILABLE"));
        if(!nativeKind().equals(reference.kind()) || !reference.equals(known.reference()) || !reference.id().equals(fact.unit().id())
                || !scope.equals(fact.unit().context().scope()) || !fact.producer().run().scope().equals(owner.scope())
                || !fact.producer().run().runId().equals(candidate.run().id()) || !fact.producer().nodeId().equals(candidate.node().id())
                || !fact.callIdentity().equals(preparation.callIdentity()) || !fact.callPlan().equals(preparation.plan())
                || fact.returnedArtifact()==null || !NativePreprocessCall.outcome(fact,reference).equals(known))throw drift();
        if(!preparation.plan().targetCode().equals("pdfbox.native-text"))return new NativeMetrics(0,null);
        var value=fact.returnedArtifact().metadata().get("textLength");
        if(!(value instanceof Number))throw drift();
        final int length;
        try { length=new java.math.BigDecimal(value.toString()).intValueExact(); } catch(ArithmeticException invalid) { throw drift(); }
        if(length<0 || length>67108864)throw drift();
        return new NativeMetrics(length,null);
    }
    private static IllegalStateException drift() { return new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_DRIFT"); }
}
