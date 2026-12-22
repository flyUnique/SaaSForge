package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProjectionFramesTest {
    private final FileParseArtifactRepository artifacts=mock(FileParseArtifactRepository.class);
    private final StageDefinition stage=new StageDefinition(FileParseStageCode.CLEAN,"flow.clean","1","native",1,false,Map.of());
    private FileParseQualityFlowProjection.Input input(FileParseExecutionScope scope) {
        var plan=mock(FileParseUnitPlan.class);when(plan.artifactIds()).thenReturn(List.of(62L,61L));when(plan.groupId()).thenReturn(31L);
        var unit=mock(FileParseUnitSnapshot.class);when(unit.scope()).thenReturn(scope);when(unit.plan()).thenReturn(plan);when(unit.createdArtifactIds()).thenReturn(List.of(62L));
        return new FileParseQualityFlowProjection.Input(31L,stage,List.of(new FileParseProjectionInput.Candidate("root-a",List.of("artifact:61","artifact:62"),JsonContractSupport.strictMapper().readTree("{\"value\":\"actual\"}"))),Map.of("root-a",unit),List.of(),List.of(),List.of(),List.of());
    }
    private FileParseArtifact artifact(long app,long id) {
        var value=mock(FileParseArtifact.class);when(value.artifactId()).thenReturn(id);when(value.tenantId()).thenReturn(7L);when(value.sourceAppId()).thenReturn(app);
        when(value.requestId()).thenReturn(10L);when(value.checksumSha256()).thenReturn("a".repeat(64));return value;
    }
    @Test void nativeFrameKeepsExactGroupRootAndSortedDistinctSourceIdentitiesInBothApps() {
        for(long app:List.of(21L,22L)) {
            var scope=new FileParseExecutionScope(7L,app,10L);var first=artifact(app,61);var second=artifact(app,62);
            when(artifacts.findById(7L,app,10L,61L)).thenReturn(Optional.of(first));when(artifacts.findById(7L,app,10L,62L)).thenReturn(Optional.of(second));
            var frame=new FileParseProjectionFrames(JsonContractSupport.strictMapper(),artifacts).build(scope,input(scope));
            assertThat(frame.at("/source/groupId").asString()).isEqualTo("31");assertThat(frame.at("/source/rootCodes/0").asString()).isEqualTo("root-a");
            assertThat(frame.at("/source/artifacts")).extracting(value->value.path("artifactId").asString()).containsExactly("61","62");
            assertThat(frame.at("/candidates/0/value/value").asString()).isEqualTo("actual");
            assertThat(frame.path("retainedProblems")).isEmpty();
        }
    }
    @Test void aStandaloneFrameUsesOnlyTheActualScopedConfirmedGroupMembership() {
        for(long app:List.of(21L,22L)) {
            var scope=new FileParseExecutionScope(7L,app,10L);var groups=mock(io.saasforge.fileparsing.port.FileParseGroupRepository.class);
            var group=mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);when(group.groupId()).thenReturn(31L);when(group.tenantId()).thenReturn(7L);when(group.sourceAppId()).thenReturn(app);when(group.requestId()).thenReturn(10L);when(group.state()).thenReturn(io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
            var first=member(app,61L,0);var second=member(app,62L,1);
            when(groups.findById(7L,app,10L,31L)).thenReturn(Optional.of(group));when(groups.findItemsByGroup(7L,app,10L,31L,10001)).thenReturn(List.of(first,second));
            var a=artifact(app,61);var b=artifact(app,62);when(artifacts.findById(7L,app,10L,61L)).thenReturn(Optional.of(a));when(artifacts.findById(7L,app,10L,62L)).thenReturn(Optional.of(b));
            var candidates=List.of(new FileParseProjectionInput.Candidate("group-31",List.of("artifact:61","artifact:62"),JsonContractSupport.strictMapper().readTree("{\"name\":\"actual\"}")));
            var input=new FileParseQualityFlowProjection.Input(31L,stage,candidates,Map.of(),List.of(),List.of(),List.of(),List.of());
            var frames=new FileParseProjectionFrames(JsonContractSupport.strictMapper(),artifacts,groups);
            var frame=frames.buildStandalone(scope,input);assertThat(frame.at("/source/rootCodes/0").asString()).isEqualTo("group-31");
            assertThat(frame.at("/source/artifacts")).extracting(value->value.path("artifactId").asString()).containsExactly("61","62");
            when(group.sourceAppId()).thenReturn(app==21?22L:21L);
            assertThatThrownBy(()->frames.buildStandalone(scope,input)).hasMessage("FLOW_PROJECTION_FRAME_INVALID");
        }
    }
    private io.saasforge.fileparsing.core.workspace.FileParseGroupItem member(long app,long artifact,int order) {
        var item=mock(io.saasforge.fileparsing.core.workspace.FileParseGroupItem.class);when(item.tenantId()).thenReturn(7L);when(item.sourceAppId()).thenReturn(app);when(item.requestId()).thenReturn(10L);
        when(item.groupId()).thenReturn(31L);when(item.artifactId()).thenReturn(artifact);when(item.itemOrder()).thenReturn(order);return item;
    }
    @Test void aForeignArtifactCannotEnterAnOtherwiseValidNativeProjectionFrame() {
        var scope=new FileParseExecutionScope(7L,21L,10L);var foreign=artifact(22,61);
        when(artifacts.findById(7L,21L,10L,61L)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(()->new FileParseProjectionFrames(JsonContractSupport.strictMapper(),artifacts).build(scope,input(scope))).hasMessage("FLOW_PROJECTION_FRAME_INVALID");
    }
}
