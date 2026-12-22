package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseUnroutedFlowRootsTest {
    private static final String HASH="a".repeat(64);
    private final FileParseExecutionUnitRepository units=mock(FileParseExecutionUnitRepository.class);
    private final FileParseProfileRepository profiles=mock(FileParseProfileRepository.class);
    private record Fixture(FileParseProcessorContext context,FileParseStageWorkspaceView workspace,FileParseExecutionScope scope) { }
    private Fixture fixture(long app) {
        var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);when(request.profileVersionId()).thenReturn(500L);when(request.businessHandlerCode()).thenReturn("handler");
        var workspace=mock(FileParseStageWorkspaceView.class);when(workspace.request()).thenReturn(request);
        var groups=List.of(group(app,22L,1),group(app,11L,0));when(workspace.groups()).thenReturn(groups);
        var artifacts=List.of(artifact(app,102L),artifact(app,201L),artifact(app,101L));when(workspace.artifacts()).thenReturn(artifacts);
        var items=List.of(item(app,11L,102L,1),item(app,22L,201L,0),item(app,11L,101L,0));when(workspace.groupItems()).thenReturn(items);
        var parameters=Map.<String,Object>of("flow",Map.of());
        var profile=mock(FileParseProfileVersion.class);when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(500L);when(profile.businessHandlerCode()).thenReturn("handler");when(profile.contentHash()).thenReturn(HASH);when(profile.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
        when(profile.stageConfig()).thenReturn(List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"flow.extract","1","native",1,false,parameters)));
        when(profiles.findVersionById(app,500L)).thenReturn(Optional.of(profile));
        var scope=new FileParseExecutionScope(7L,app,10L);when(units.findByRequest(scope)).thenReturn(List.of());
        return new Fixture(new FileParseProcessorContext(7L,app,10L,FileParseStageCode.EXTRACT,Map.of(),parameters,workspace,null,40L),workspace,scope);
    }
    @Test void realConfirmedGroupsKeepExactSourceOrderAndNativePlanDigestsInBothApps() {
        for(long app:List.of(21L,22L)) {
            var f=fixture(app);var roots=new FileParseUnroutedFlowRoots(units,profiles,JsonContractSupport.strictMapper()).plan(f.context);
            assertThat(roots).extracting(FileParseUnitPlan::unitCode).containsExactly("group-11-unit-00000","group-22-unit-00000");
            assertThat(roots.getFirst().artifactIds()).containsExactly(101L,102L);assertThat(roots.get(1).artifactIds()).containsExactly(201L);
            assertThat(roots).allSatisfy(root->{assertThat(root.kind()).isEqualTo(FileParseUnitKind.ROOT);assertThat(root.profileVersionId()).isEqualTo(500L);assertThat(root.businessHandlerCode()).isEqualTo("handler");});
            assertThat(roots.getFirst().inputDigest()).isEqualTo(FileParseUnitInputDigest.compute(500L,HASH,"flow.extract","1",f.context.safeParameters(),List.of(new FileParseUnitInputDigest.Source(101L,HASH),new FileParseUnitInputDigest.Source(102L,HASH)),JsonContractSupport.strictMapper()));
        }
    }
    @Test void existingActualRoutedRootsAreConsumedWithoutRewritingTheirFrozenTargetOrDecisionEvidence() {
        var f=fixture(21L);var plan=new FileParseUnitPlan("actual-routed-root",11L,List.of(101L),600L,"target-handler","flow.extract","1",Map.of("flow",Map.of(),"_fileParseDecision",Map.of("profileContentHash",HASH)),HASH,null,FileParseUnitKind.ROOT,null);
        var row=new FileParseUnitSnapshot(71L,f.scope,plan,FileParseUnitSnapshot.State.PENDING,7,0,null,null,null,List.of(),null,true);
        when(units.findByRequest(f.scope)).thenReturn(List.of(row));org.mockito.Mockito.clearInvocations(profiles);
        assertThat(new FileParseUnroutedFlowRoots(units,profiles,JsonContractSupport.strictMapper()).plan(f.context)).containsExactly(plan);verifyNoInteractions(profiles);
    }
    @Test void foreignSourceFactsAndUnconfirmedGroupsCannotBecomeRootPlans() {
        var f=fixture(22L);var foreign=List.of(artifact(21L,101L),artifact(22L,102L),artifact(22L,201L));when(f.workspace.artifacts()).thenReturn(foreign);
        assertThatThrownBy(()->new FileParseUnroutedFlowRoots(units,profiles,JsonContractSupport.strictMapper()).plan(f.context)).hasMessage("FLOW_NATIVE_ROOT_PLAN_INVALID");
        var f2=fixture(22L);var group=group(22L,11L,0);when(group.state()).thenReturn(FileParseGroupState.DRAFT);when(f2.workspace.groups()).thenReturn(List.of(group));
        assertThatThrownBy(()->new FileParseUnroutedFlowRoots(units,profiles,JsonContractSupport.strictMapper()).plan(f2.context)).hasMessage("FLOW_NATIVE_ROOT_PLAN_INVALID");
    }
    private static FileParseGroup group(long app,long id,int order) {var group=mock(FileParseGroup.class);when(group.tenantId()).thenReturn(7L);when(group.sourceAppId()).thenReturn(app);when(group.requestId()).thenReturn(10L);when(group.groupId()).thenReturn(id);when(group.groupOrder()).thenReturn(order);when(group.state()).thenReturn(FileParseGroupState.CONFIRMED);return group;}
    private static FileParseArtifact artifact(long app,long id) {var artifact=mock(FileParseArtifact.class);when(artifact.tenantId()).thenReturn(7L);when(artifact.sourceAppId()).thenReturn(app);when(artifact.requestId()).thenReturn(10L);when(artifact.artifactId()).thenReturn(id);when(artifact.artifactRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE);when(artifact.checksumSha256()).thenReturn(HASH);return artifact;}
    private static FileParseGroupItem item(long app,long group,long artifact,int order) {var item=mock(FileParseGroupItem.class);when(item.tenantId()).thenReturn(7L);when(item.sourceAppId()).thenReturn(app);when(item.requestId()).thenReturn(10L);when(item.groupId()).thenReturn(group);when(item.artifactId()).thenReturn(artifact);when(item.itemOrder()).thenReturn(order);return item;}
}
