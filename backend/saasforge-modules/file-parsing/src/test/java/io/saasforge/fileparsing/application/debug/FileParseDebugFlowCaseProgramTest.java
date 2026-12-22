package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.SCOPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Actual compiled pure stages; native metadata/input/proof ports are controlled to isolate Case coordination. */
class FileParseDebugFlowCaseProgramTest {
    @Test void twoSidesAndTwoRootsAdvanceInStageOrderAndRejectPartialOrFutureFrontiers() {
        try(var pure=new FileParsePureFlowFixtures()) {
            var clean=pure.stage(FileParseStageCode.CLEAN,Map.of("rules",Map.of("version","clean-1","trim",true)),10L,"profile");
            var map=pure.stage(FileParseStageCode.MAP,Map.of("rules",Map.of("version","map-1","fields",List.of())),10L,"profile");
            var extract=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"builtin.native-extract","1","local-only-v1",1,false,Map.of());
            var original=FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE);var definition=original.definition();
            var target=new FileParseDebugTarget(original.kind(),original.profileId(),original.versionId(),0,null,HASH,new FileParseProfileDefinition(
                    definition.appId(),definition.profileCode(),definition.displayName(),1,definition.businessHandlerCode(),definition.inputPolicy(),
                    List.of(extract,clean,map),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy()));
            var roots=List.of(new FileParseDebugTechnicalPlan.Root("root-a",21L,22L,List.of(401L),List.of(),List.of(),
                            List.of(new FileParseDebugTechnicalPlan.Call("extract",List.of(401L),extract,null,JSON.createObjectNode(),List.of()))),
                    new FileParseDebugTechnicalPlan.Root("root-b",31L,32L,List.of(402L),List.of(),List.of(),
                            List.of(new FileParseDebugTechnicalPlan.Call("extract",List.of(402L),extract,null,JSON.createObjectNode(),List.of()))));
            var technical=new FileParseDebugTechnicalPlan(1,FileParseDebugRecords.Mode.PARSE_COMPARE,HASH,target.digest(),HASH,FileParseProjectionDescriptor.Limits.DEFAULT,
                    JSON.createObjectNode(),List.of(clean,map),roots);
            var sides=java.util.Arrays.stream(FileParseDebugPlan.Side.values()).map(side -> new FileParseDebugPlan(side,400L,HASH,List.of(401L,402L),target,
                    JSON.createObjectNode().set("technicalPlan",JSON.valueToTree(technical)),List.of())).toList();
            var selected=new FileParseDebugPlan.Case(0,300L,sides);var frozen=JSON.valueToTree(Map.of("cases",List.of(selected)));
            var run=new FileParseDebugRecords.Run(100L,SCOPE,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.RunState.RUNNING,"key",CanonicalJson.sha256Hex(frozen),frozen,
                    9L,200L,null,0,0,1,0,0,0,0,0,NOW,NOW.plusSeconds(60),null,null,null);
            var item=new FileParseDebugRecords.RunCase(101L,SCOPE,100L,0,300L,FileParseDebugRecords.CaseState.RUNNING,1,"actual-case-token",NOW.plusSeconds(30),null,null,null,null,null,0,null,null);
            var lease=new FileParseDebugRecords.Lease(item,0);var parent=mock(AsyncJob.class);when(parent.jobId()).thenReturn(200L);when(parent.attempts()).thenReturn(3);
            var repository=mock(FileParseDebugRepository.class);var owners=mock(FileParseDebugExecutionOwner.class);
            when(owners.requireParent(parent)).thenReturn(run);when(owners.requireActive(any())).thenReturn(run);
            when(repository.findRevision(SCOPE,300L)).thenReturn(Optional.of(new FileParseDebugRecords.Revision(300L,SCOPE,20L,1,null,400L,JSON.createObjectNode(),HASH,
                    "expected",HASH,FileParseGoldenAssertions.exact(),9L,NOW)));
            var flows=mock(FileParseFlowRunRepository.class);var proofs=mock(FileParseFlowProofVerifier.class);
            var starter=mock(FileParseDebugFlowStarter.class);var finalizer=mock(FileParseDebugFlowFinalizer.class);
            var frontiers=new ArrayList<List<FileParseDebugFlowStarter.Slot>>();
            when(starter.start(any(),any(),anyList())).thenAnswer(call -> {
                List<FileParseDebugFlowStarter.Slot> slots=call.getArgument(2);frontiers.add(slots);
                var refs=java.util.stream.IntStream.range(0,slots.size()).mapToObj(i -> new FileParseFlowRunRef(new FileParseFlowScope(7L,10L),1000L+100L*(frontiers.size()-1)+i)).toList();
                return new FileParseDebugRepository.DebugFlowSupervision(SCOPE,100L,101L,0,1,frontiers.size(),run.deadline(),refs);
            });
            var program=new FileParseDebugFlowCaseProgram(repository,owners,flows,proofs,starter,finalizer,(execution,side,root,stage,previous) -> {
                if(stage.stageCode()==FileParseStageCode.CLEAN)assertThat(previous).isEmpty();
                else {
                    assertThat(previous).hasSize(2);
                    assertThat(previous).allSatisfy(result -> {
                        var owner=(FileParseFlowOwner.DebugOwner)result.proof().owner();assertThat(owner.side().name()).isEqualTo(side.side().name());
                        assertThat(owner.owningStage()).isEqualTo(FileParseStageCode.CLEAN);
                    });
                }
                return JSON.createObjectNode();
            });
            assertThat(program.start(lease,parent)).isPresent();assertThat(frontiers).hasSize(1);
            assertThat(frontiers.getFirst()).hasSize(4).extracting(FileParseDebugFlowStarter.Slot::stage).containsOnly(FileParseStageCode.CLEAN);
            assertThat(frontiers.getFirst().stream().map(slot -> slot.side().side()+"/"+slot.rootCode()).distinct()).hasSize(4);
            var scope=new FileParseFlowScope(7L,10L);
            var cleanHistory=history(run,sides,roots,clean.frozenFlow().plan(),1000);
            when(flows.debugCase(scope,100L,101L,0,100)).thenReturn(cleanHistory);
            qualify(proofs,cleanHistory,clean.frozenFlow().plan());
            var finalized=new FileParseDebugRepository.CaseFinalizeLease(lease,3);
            program.finish(finalized,parent);
            assertThat(frontiers).hasSize(2);assertThat(frontiers.getLast()).hasSize(4).extracting(FileParseDebugFlowStarter.Slot::stage).containsOnly(FileParseStageCode.MAP);
            when(flows.debugCase(scope,100L,101L,0,100)).thenReturn(cleanHistory.subList(0,3));
            assertThatThrownBy(() -> program.finish(finalized,parent)).hasMessage("DEBUG_FLOW_FRONTIER_INCOMPLETE");assertThat(frontiers).hasSize(2);
            var mapHistory=history(run,sides,roots,map.frozenFlow().plan(),1100);qualify(proofs,mapHistory,map.frozenFlow().plan());
            when(flows.debugCase(scope,100L,101L,0,100)).thenReturn(mapHistory);
            assertThatThrownBy(() -> program.finish(finalized,parent)).hasMessage("DEBUG_FLOW_STAGE_ORDER_CHANGED");assertThat(frontiers).hasSize(2);
            var complete=new ArrayList<>(cleanHistory);complete.addAll(mapHistory);when(flows.debugCase(scope,100L,101L,0,100)).thenReturn(complete);
            program.finish(finalized,parent);verify(finalizer).finish(finalized,parent);assertThat(frontiers).hasSize(2);
        }
    }
    private static List<FileParseFlowRuntimeRecords.FlowRunSnapshot> history(FileParseDebugRecords.Run run,List<FileParseDebugPlan> sides,
            List<FileParseDebugTechnicalPlan.Root> roots,FileParseFlowPlan plan,long firstId) {
        var result=new ArrayList<FileParseFlowRuntimeRecords.FlowRunSnapshot>();
        for(var side:sides)for(var root:roots) {
            var owner=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,10L),100L,101L,FileParseFlowOwner.Side.valueOf(side.side().name()),root.rootCode(),
                    plan.stageCode(),FileParseFlowOwner.Purpose.STAGE,null,side.digest(),null);
            var body=new FileParseFlowRuntimeRecords.Payload(JSON.createObjectNode(),262144);
            result.add(new FileParseFlowRuntimeRecords.FlowRunSnapshot(firstId+result.size(),owner,new FileParseFlowRuntimeRecords.DefinitionReference(
                    FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:100",run.frozenDigest()),plan.digest(),CanonicalJson.sha256Hex(body.json()),body,body,
                    FileParseFlowState.SUCCEEDED,1,0,200L,null,1,run.deadline(),new FileParseFlowRuntimeRecords.Budget(0,0,0),
                    new FileParseFlowRuntimeRecords.Requester("SYS_USER",9L,null),"async-job:200/attempt:3",NOW,NOW,1,CanonicalJson.sha256Hex(body.json()),null,null));
        }
        return List.copyOf(result);
    }
    private static void qualify(FileParseFlowProofVerifier verifier,List<FileParseFlowRuntimeRecords.FlowRunSnapshot> history,FileParseFlowPlan plan) {
        for(var graph:history)when(verifier.prove(graph.owner(),new FileParseFlowRunRef(graph.owner().scope(),graph.id()))).thenReturn(new VerifiedFlowResult(
                new FileParseFlowProof(1,graph.owner(),graph.id(),plan.digest(),graph.inputDigest(),graph.resultDigest(),List.of(),List.of(),List.of()),
                plan,FileParseToolResult.success(JSON.createObjectNode()),JSON.createObjectNode()));
    }
}
