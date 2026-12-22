package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseFlowExtractProcessorTest {
    @Test void aRealUnitInvokesOnlyItsOwnGraphWhileTheOuterStageUsesNativeRootAggregation() {
        var inner=mock(FileParseToolFlowHostProcessor.class);var roots=mock(FileParseUnroutedFlowRoots.class);var routed=mock(DocumentRoutedExtractProcessor.class);
        var descriptor=FileParseProcessorDescriptor.builder("flow.extract","1",FileParseStageCode.EXTRACT).build();when(inner.descriptor()).thenReturn(descriptor);
        var host=new FileParseFlowExtractProcessor(inner,roots,routed);
        var unit=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.EXTRACT,Map.of("_fileParseUnitId","71"));var result=FileParseProcessorResult.success(Map.of("accepted",true));
        when(inner.execute(unit)).thenReturn(result);assertThat(host.execute(unit)).isSameAs(result);verifyNoInteractions(roots,routed);
        var stage=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.EXTRACT,Map.of());var plan=mock(FileParseUnitPlan.class);var plans=List.of(plan);
        when(roots.plan(stage)).thenReturn(plans);when(routed.execute(stage,plans)).thenReturn(result);
        assertThat(host.execute(stage)).isSameAs(result);verify(routed).execute(stage,plans);verify(inner).execute(unit);
    }
    @Test void nativeAggregationConsumesTheExplicitRealRootBatchWithoutASecondRepositoryPlanRead() {
        var scope=new FileParseExecutionScope(7L,21L,10L);var context=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.EXTRACT,Map.of());
        var plan=new FileParseUnitPlan("root",110L,List.of(61L),500L,"handler","flow.extract","1",Map.of("flow",Map.of()),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
        var payload=JsonContractSupport.strictMapper().valueToTree(Map.of("extractedCandidate",Map.of("text","real")));
        var unit=new FileParseUnitSnapshot(71L,scope,plan,FileParseUnitSnapshot.State.SUCCEEDED,7,1,null,payload,CanonicalJson.sha256Hex(payload),List.of(201L,202L),null,false);
        var execution=mock(FileParseUnitExecutionService.class);var repository=mock(FileParseExecutionUnitRepository.class);var plans=List.of(plan);
        when(execution.execute(context,plans)).thenReturn(new FileParseUnitBatchResult.Complete(List.of(unit)));
        var result=new DocumentRoutedExtractProcessor(execution,repository,JsonContractSupport.strictMapper()).execute(context,plans);
        var json=JsonContractSupport.strictMapper().valueToTree(result.safePayload());
        assertThat(json.path("extractedUnitCandidates").get(0).path("groupId").asString()).isEqualTo("110");
        assertThat(json.path("extractedUnitCandidates").get(0).path("candidate").path("text").asString()).isEqualTo("real");
        assertThat(result.createdArtifactIds()).containsExactly(201L,202L);verifyNoInteractions(repository);
    }
}
