package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.NativePreprocessCall;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeQualitySource;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PreprocessNativeQualitySourceTest {
    @Test void originalNativeTextMetricsAreScopedAndNeverInventAConfidence() {
        for(Long app:List.of(21L,22L)) {
            var repository=mock(FileParseFlowPreprocessRepository.class);var source=new PreprocessNativeQualitySource(repository);
            var scope=new FileParseFlowScope(7L,app);var production=new FileParseExecutionScope(7L,app,10L);
            var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(scope,10L,FileParseStageCode.PREPROCESS));when(run.id()).thenReturn(1L);
            var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);when(node.id()).thenReturn(2L);
            var plan=new NativeCallPlan("PREPROCESS_UNIT","pdfbox.native-text","1","a".repeat(64),"b".repeat(64),"text",1,Instant.parse("2026-11-01T00:30:00Z"));
            var reference=new FileParseFlowRuntimeRecords.NativeReference("PREPROCESS_UNIT",61L,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
            var producer=new FlowNodeRef(new FileParseFlowRunRef(scope,1L),2L);
            var stored=new PreparedNativeArtifact(producer,3L,reference,plan.digest(),31L,"b".repeat(64),FileParseArtifactRole.NATIVE_TEXT,"stored-text","text.txt","text/plain",27,"c".repeat(64),null,0,null,Map.of("textLength",27));
            var unit=mock(FileParsePreprocessUnit.class);when(unit.id()).thenReturn(61L);when(unit.context()).thenReturn(new FileParsePreprocessContext(production,40L,7));
            var fact=new FileParseFlowPreprocessRepository.NativeFact(unit,producer,3L,"original-call",plan,null,null,stored,null);
            when(repository.find(production,61L)).thenReturn(Optional.of(fact));
            var preparation=new FileParseFlowRecoveryRepository.NativePreparation(4L,plan,reference,"original-call");
            var candidate=new FileParseFlowRecoveryRepository.Candidate(run,node,mock(FileParseFlowRuntimeRecords.AttemptSnapshot.class),List.of(preparation));
            var known=(NativeCallOutcome.KnownReturned)NativePreprocessCall.outcome(fact,reference);
            var metrics=source.observe(candidate,preparation,known);assertThat(metrics.textLength()).isEqualTo(27);assertThat(metrics.confidence()).isNull();
            var forged=new NativeCallOutcome.KnownReturned(reference,JsonContractSupport.strictMapper().readTree("{\"metadata\":{\"textLength\":999}}"));
            assertThatThrownBy(()->source.observe(candidate,preparation,forged)).hasMessage("FLOW_QUALITY_NATIVE_SOURCE_DRIFT");
        }
    }
}
