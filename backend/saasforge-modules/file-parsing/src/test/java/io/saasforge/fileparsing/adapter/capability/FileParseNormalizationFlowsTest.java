package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Native coordination only; durable independent Flow acceptance is exercised by the actual production port/HTTP gates. */
class FileParseNormalizationFlowsTest {
    final JsonMapper json=new JsonMapper();
    final FileParseProductionProjectionTargets targets=mock(FileParseProductionProjectionTargets.class);
    final FileParseExecutionUnitRepository units=mock(FileParseExecutionUnitRepository.class);
    final FileParseProjectionFrames frames=mock(FileParseProjectionFrames.class);
    final FileParseProjectionStageFlowPort flows=mock(FileParseProjectionStageFlowPort.class);
    final FileParseNormalizationFlows coordinator=new FileParseNormalizationFlows(targets,units,frames,flows,json);
    FileParseProcessorContext context(Long app,boolean flow) {
        var scope=new FileParseExecutionScope(7L,app,10L);var group=mock(FileParseGroup.class);
        when(group.groupId()).thenReturn(31L);when(group.tenantId()).thenReturn(7L);when(group.sourceAppId()).thenReturn(app);when(group.requestId()).thenReturn(10L);when(group.state()).thenReturn(FileParseGroupState.CONFIRMED);
        var request=mock(FileParseRequestSnapshot.class);when(request.profileVersionId()).thenReturn(100L);
        var workspace=mock(FileParseStageWorkspaceView.class);when(workspace.request()).thenReturn(request);when(workspace.groups()).thenReturn(List.of(group));
        var member=new io.saasforge.fileparsing.core.workspace.FileParseGroupItem(41L,7L,app,10L,31L,61L,0,io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole.PAGE,"SYSTEM",null,"actual-preprocess",java.time.Instant.EPOCH);
        when(workspace.groupItems()).thenReturn(List.of(member));
        var profile=mock(FileParseProfileVersion.class);var stage=new StageDefinition(FileParseStageCode.NORMALIZE,flow?"flow.normalize":"builtin.normalize","1","local-only-v1",1,false,Map.of());
        var target=new FileParseProductionProjectionTargets.Target(group,profile,profile,profile,stage);
        when(targets.resolve(scope,List.of(31L),100L,FileParseStageCode.NORMALIZE)).thenReturn(Map.of(31L,target));
        when(flows.begin(any())).thenAnswer(call->call.getArgument(0));
        var payload=Map.<String,Object>of("stageAttempt",1,"normalizedCandidateGroups",List.of(Map.of("groupId","31","candidate",Map.of("name"," A "))),
                "_fileParseTransformExecutions",List.of(),"_fileParsePendingQuality",List.of(Map.of("retained","fact")));
        return new FileParseProcessorContext(7L,app,10L,FileParseStageCode.NORMALIZE,payload,Map.of(),workspace,null,50L);
    }
    @Test void ordinaryNormalizeRemainsWithItsExistingProcessorWhenNoEffectiveGroupUsesFlow() {
        var context=context(21L,false);assertThat(coordinator.execute(context)).isEmpty();verifyNoInteractions(flows,frames,units);
    }
    @Test void routedRootCandidatesAreNormalizedInTheirActualUnitViewRatherThanSilentlySkipped() {
        var base=context(21L,true);var scope=new FileParseExecutionScope(7L,21L,10L);
        var plan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("actual-root",31L,List.of(61L),100L,"handler","flow.extract","1",Map.of(),"a".repeat(64),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
        var body=json.readTree("{\"extractedCandidate\":{\"name\":\" A \"}}");
        var unit=new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(91L,scope,plan,io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED,1,1,null,body,CanonicalJson.sha256Hex(body),List.of(),null,false);
        when(units.findByRequest(scope)).thenReturn(List.of(unit));
        var context=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.NORMALIZE,Map.of("stageAttempt",1,"extractedUnitCandidates",List.of(Map.of("unitCode","actual-root","groupId","31","candidate",Map.of("name"," A ")))),Map.of(),base.workspace(),null,50L);
        var frame=json.readTree("""
            {"source":{"groupId":"31","rootCodes":["actual-root"],"artifacts":[{"artifactId":"61","checksumSha256":"HASH"}]},"candidates":[{"rootCode":"actual-root","sourceRefs":["artifact:61"],"value":{"name":" A "}}],"retainedProblems":[],"transformations":[],"executions":[]}
            """.replace("HASH","a".repeat(64)));
        when(frames.build(any(),any())).thenReturn(frame);
        var result=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)result.at("/candidates/0/value")).put("name","A");
        var proof=new FileParseFlowProof(1,new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,21L),10L,FileParseStageCode.NORMALIZE,31L),71L,"a".repeat(64),
                CanonicalJson.sha256Hex(json.createObjectNode().set("projection",frame)),CanonicalJson.sha256Hex(json.createObjectNode().set("projection",result)),List.of(),List.of(),List.of());
        when(flows.execute(any(),any())).thenReturn(new FileParseQualityFlowProjection.Output(result,json.valueToTree(proof)));
        var accepted=coordinator.execute(context).orElseThrow();
        assertThat(json.<tools.jackson.databind.JsonNode>valueToTree(accepted.safePayload().get("extractedUnitCandidates")).at("/0/candidate/name").asString()).isEqualTo("A");
        assertThat(accepted.safePayload()).doesNotContainKey("normalizedCandidateGroups");
    }
    @Test void aFlowContextWithoutActualGroupOrUnitCandidatesCannotFallBackToOrdinaryNormalization() {
        var base=context(21L,true);
        var missing=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.NORMALIZE,Map.of("normalizedCandidate",Map.of("name"," A ")),Map.of("flow",Map.of()),base.workspace(),null,50L);
        assertThatThrownBy(()->coordinator.execute(missing)).hasMessage("FLOW_NORMALIZATION_SOURCE_OR_OUTPUT_INVALID");verifyNoInteractions(flows,units,frames);
    }
    @Test void pendingSecondGroupRetainsTheFirstGroupsActualProofAnchorAndOneSharedTick() {
        var base=context(21L,true);var scope=new FileParseExecutionScope(7L,21L,10L);
        var first=targets.resolve(scope,List.of(31L),100L,FileParseStageCode.NORMALIZE).get(31L);
        var secondGroup=mock(FileParseGroup.class);when(secondGroup.groupId()).thenReturn(32L);when(secondGroup.tenantId()).thenReturn(7L);
        when(secondGroup.sourceAppId()).thenReturn(21L);when(secondGroup.requestId()).thenReturn(10L);when(secondGroup.state()).thenReturn(FileParseGroupState.CONFIRMED);
        var second=new FileParseProductionProjectionTargets.Target(secondGroup,first.root(),first.target(),first.definition(),first.stage());
        when(targets.resolve(scope,List.of(31L,32L),100L,FileParseStageCode.NORMALIZE)).thenReturn(Map.of(31L,first,32L,second));
        var member=new io.saasforge.fileparsing.core.workspace.FileParseGroupItem(42L,7L,21L,10L,32L,62L,0,io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole.PAGE,"SYSTEM",null,"actual-preprocess",java.time.Instant.EPOCH);
        var members=List.of(base.workspace().groupItems().getFirst(),member);when(base.workspace().groupItems()).thenReturn(members);
        var context=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.NORMALIZE,Map.of("stageAttempt",1,"normalizedCandidateGroups",List.of(
                Map.of("groupId","31","candidate",Map.of("name"," A ")),Map.of("groupId","32","candidate",Map.of("name"," B ")))),Map.of(),base.workspace(),null,50L);
        when(frames.buildStandalone(any(),any())).thenAnswer(call->{
            FileParseQualityFlowProjection.Input input=call.getArgument(1);return json.valueToTree(Map.of("source",Map.of("groupId",input.groupId().toString(),"rootCodes",input.candidates().stream().map(io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate::rootCode).toList(),
                    "artifacts",input.candidates().stream().flatMap(candidate->candidate.sourceRefs().stream()).distinct().map(ref->Map.of("artifactId",ref.substring("artifact:".length()),"checksumSha256","a".repeat(64))).toList()),
                    "candidates",input.candidates(),"retainedProblems",List.of(),"transformations",List.of(),"executions",List.of()));
        });
        when(flows.execute(any(),any())).thenAnswer(call->{
            FileParseQualityFlowProjection.Input input=call.getArgument(1);
            if(input.groupId().equals(32L))throw new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending(java.time.Instant.EPOCH,"WAITING_NODES",List.of(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(new FileParseFlowScope(7L,21L),72L)));
            var frame=frames.buildStandalone(scope,input);var proof=new FileParseFlowProof(1,new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,21L),10L,FileParseStageCode.NORMALIZE,31L),71L,"a".repeat(64),
                    CanonicalJson.sha256Hex(json.createObjectNode().set("projection",frame)),CanonicalJson.sha256Hex(json.createObjectNode().set("projection",frame)),List.of(),List.of(),List.of());
            return new FileParseQualityFlowProjection.Output(frame,json.valueToTree(proof));
        });
        assertThatThrownBy(()->coordinator.execute(context)).isInstanceOfSatisfying(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending.class,
                pending->assertThat(pending.flows()).extracting(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef::runId).containsExactlyInAnyOrder(71L,72L));
        org.mockito.Mockito.verify(flows,org.mockito.Mockito.times(1)).begin(context);
    }
    @Test void actualGroupFlowsChangeOnlyCandidateValuesAndRetainTheOrdinaryReceiptPayloadInBothApps() {
        for(Long app:List.of(21L,22L)) {
            var context=context(app,true);var scope=new FileParseExecutionScope(7L,app,10L);
            var frame=json.readTree("""
                {"source":{"groupId":"31","rootCodes":["group-31"],"artifacts":[{"artifactId":"61","checksumSha256":"HASH"}]},"candidates":[{"rootCode":"group-31","sourceRefs":["artifact:61"],"value":{"name":" A "}}],"retainedProblems":[],"transformations":[],"executions":[]}
                """.replace("HASH","a".repeat(64)));
            when(frames.buildStandalone(any(),any())).thenReturn(frame);
            var result=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)result.at("/candidates/0/value")).put("name","A");
            var proof=new FileParseFlowProof(1,new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,FileParseStageCode.NORMALIZE,31L),71L,"a".repeat(64),
                    CanonicalJson.sha256Hex(json.createObjectNode().set("projection",frame)),CanonicalJson.sha256Hex(json.createObjectNode().set("projection",result)),List.of(),List.of(),List.of());
            when(flows.execute(any(),any())).thenReturn(new FileParseQualityFlowProjection.Output(result,json.valueToTree(proof)));
            var accepted=coordinator.execute(context).orElseThrow();
            assertThat(json.<tools.jackson.databind.JsonNode>valueToTree(accepted.safePayload().get("normalizedCandidateGroups")).at("/0/candidate/name").asString()).isEqualTo("A");
            assertThat(accepted.safePayload()).containsEntry("_fileParsePendingQuality",context.safeInputs().get("_fileParsePendingQuality"));
            assertThat(json.<tools.jackson.databind.JsonNode>valueToTree(accepted.safePayload().get("_fileParseFlowProofs")).get(0).path("groupId").asString()).isEqualTo("31");
            ((tools.jackson.databind.node.ObjectNode)result.path("source")).put("groupId","32");
            var forged=new FileParseFlowProof(1,proof.owner(),proof.flowRunId(),proof.planDigest(),proof.inputDigest(),
                    CanonicalJson.sha256Hex(json.createObjectNode().set("projection",result)),List.of(),List.of(),List.of());
            when(flows.execute(any(),any())).thenReturn(new FileParseQualityFlowProjection.Output(result,json.valueToTree(forged)));
            assertThatThrownBy(()->coordinator.execute(context)).hasMessage("FLOW_NORMALIZATION_SOURCE_OR_OUTPUT_INVALID");
        }
    }
}
