package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDerivedSourceProof;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowDerivedSourceProofTest {
    private static final String HASH="a".repeat(64);
    private static final class Fixture {
        final FileParseExecutionScope scope;
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        final FileParseFlowPreprocessRepository nativeFacts=mock(FileParseFlowPreprocessRepository.class);
        final FileParseArtifactRepository artifacts=mock(FileParseArtifactRepository.class);
        final FileParseArtifact anchor,first,second;
        Fixture(Long app) {
            scope=new FileParseExecutionScope(7L,app,400L);
            var owner=new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(7L,app),400L,500L,500L,FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT);
            when(run.owner()).thenReturn(owner);when(run.id()).thenReturn(1000L);
            anchor=artifact(app,401L);first=artifact(app,501L);second=artifact(app,601L);
            when(artifacts.findById(7L,app,400L,401L)).thenReturn(Optional.of(anchor));
            when(artifacts.findById(7L,app,400L,501L)).thenReturn(Optional.of(first));
            when(artifacts.findById(7L,app,400L,601L)).thenReturn(Optional.of(second));
        }
        FileParseFlowPreprocessRepository.NativeFact fact(FileParseArtifact output,FileParseArtifact parent,Long producerRun) {
            Long parentId=parent.artifactId(),outputId=output.artifactId();String outputCode=output.fileCode();
            var plan=mock(FileParsePreprocessPlan.class);when(plan.sourceArtifactId()).thenReturn(parentId);when(plan.inputDigest()).thenReturn(HASH);when(plan.digest()).thenReturn(HASH);
            var geometry=FileParseAffineGeometry.scale(8,8,8,8);
            var unit=mock(FileParsePreprocessUnit.class);when(unit.id()).thenReturn(outputId);when(unit.context()).thenReturn(new FileParsePreprocessContext(scope,20L,0));
            when(unit.plan()).thenReturn(plan);when(unit.state()).thenReturn(FileParsePreprocessUnit.State.SUCCEEDED);
            var result=mock(FileParsePreprocessResult.class);when(result.unitId()).thenReturn(outputId);when(result.planDigest()).thenReturn(HASH);when(result.artifact()).thenReturn(output);when(result.geometry()).thenReturn(geometry);when(unit.result()).thenReturn(result);
            var producer=new FlowNodeRef(new FileParseFlowRunRef(new FileParseFlowScope(scope.tenantId(),scope.sourceAppId()),producerRun),11L);
            var returned=mock(PreparedNativeArtifact.class);when(returned.preparedBy()).thenReturn(producer);when(returned.preparedAttemptId()).thenReturn(12L);
            when(returned.nativePlanDigest()).thenReturn(HASH);when(returned.sourceArtifactId()).thenReturn(parentId);when(returned.sourceDigest()).thenReturn(HASH);
            when(returned.outputRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE);when(returned.fileCode()).thenReturn(outputCode);when(returned.contentType()).thenReturn("image/png");when(returned.sizeBytes()).thenReturn(10L);when(returned.checksumSha256()).thenReturn(HASH);when(returned.pageIndex()).thenReturn(2);when(returned.geometry()).thenReturn(geometry);
            when(returned.nativeReference()).thenReturn(new FileParseFlowRuntimeRecords.NativeReference("PREPROCESS_UNIT",outputId,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"preprocess",HASH));
            var fact=new FileParseFlowPreprocessRepository.NativeFact(unit,producer,12L,"native:actual",null,null,null,returned,12L);
            when(nativeFacts.findPublishedByArtifact(scope,outputId)).thenReturn(Optional.of(fact));return fact;
        }
    }
    @Test void bothAppsAcceptOnlyAnExactPublishedSameFlowChainToTheFrozenSource() {
        for(Long app:List.of(21L,22L)) {
            var f=new Fixture(app);f.fact(f.first,f.anchor,1000L);f.fact(f.second,f.first,1000L);
            var proof=FileParseFlowDerivedSourceProof.verify(f.run,f.anchor,f.second,f.nativeFacts,f.artifacts);
            assertThat(proof.nativeUnitIds()).containsExactly(601L,501L);
            proof.require(f.run,f.anchor,f.second);
            var reference=io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(java.util.Map.of("artifactId","401","checksumSha256",HASH));
            proof.requireReference(reference,f.second);proof.require(f.run,reference,f.second);
            var wrong=io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(java.util.Map.of("artifactId","402","checksumSha256",HASH));
            assertThatThrownBy(()->proof.require(f.run,wrong,f.second)).hasMessage("FLOW_DERIVED_SOURCE_UNPROVEN");
            when(f.second.width()).thenReturn(7);
            assertThatThrownBy(()->proof.require(f.run,f.anchor,f.second)).hasMessage("FLOW_DERIVED_SOURCE_UNPROVEN");
            when(f.second.width()).thenReturn(8);
            var foreign=artifact(app==21L?22L:21L,601L);
            assertThatThrownBy(()->proof.require(f.run,f.anchor,foreign)).hasMessage("FLOW_DERIVED_SOURCE_UNPROVEN");
        }
    }
    @Test void foreignFlowUnpublishedCycleAndDifferentOriginalPageRejectBeforeAnyFileOrProviderIo() {
        for(String invalid:List.of("flow","unpublished","cycle","original")) {
            var f=new Fixture(21L);var fact=f.fact(f.first,invalid.equals("cycle")?f.first:f.anchor,invalid.equals("flow")?1001L:1000L);
            if(invalid.equals("unpublished"))when(fact.unit().state()).thenReturn(FileParsePreprocessUnit.State.RUNNING);
            var original=invalid.equals("original")?artifact(21L,402L):f.anchor;
            assertThatThrownBy(()->FileParseFlowDerivedSourceProof.verify(f.run,original,f.first,f.nativeFacts,f.artifacts)).hasMessage("FLOW_DERIVED_SOURCE_UNPROVEN");
        }
    }
    private static FileParseArtifact artifact(Long app,Long id) {
        var value=mock(FileParseArtifact.class);when(value.artifactId()).thenReturn(id);when(value.tenantId()).thenReturn(7L);when(value.sourceAppId()).thenReturn(app);when(value.requestId()).thenReturn(400L);
        when(value.checksumSha256()).thenReturn(HASH);when(value.artifactRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE);when(value.fileCode()).thenReturn("actual-"+id);when(value.contentType()).thenReturn("image/png");when(value.sizeBytes()).thenReturn(10L);
        when(value.pageIndex()).thenReturn(2);when(value.width()).thenReturn(8);when(value.height()).thenReturn(8);return value;
    }
}
