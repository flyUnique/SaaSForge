package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.SCOPE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Reusable pure Golden identity fixture; no native execution or persisted production owner is fabricated. */
class FileParseDebugFlowFixture {
    final FileParseDebugRepository repository=mock(FileParseDebugRepository.class);
    final FileParseDebugFlowAuthorityPort authority=mock(FileParseDebugFlowAuthorityPort.class);
    final FileParseDebugAuthorization authorization=mock(FileParseDebugAuthorization.class);
    final DebugFlowOwnerAdapter owners=new DebugFlowOwnerAdapter(authority,repository,authorization,Clock.fixed(NOW,ZoneOffset.UTC));

    VerifiedDebugFlowOwner child(String rootCode,String overrideDigest,FileParseDebugRecords.Mode mode) {
        return child(rootCode,overrideDigest,mode,FileParseStageCode.EXTRACT);
    }
    VerifiedDebugFlowOwner child(String rootCode,String overrideDigest,FileParseDebugRecords.Mode mode,FileParseStageCode owningStage) {
        return child(rootCode,overrideDigest,mode,owningStage,10L);
    }
    VerifiedDebugFlowOwner child(String rootCode,String overrideDigest,FileParseDebugRecords.Mode mode,FileParseStageCode owningStage,Long app) {
        var debugScope=new FileParseDebugRecords.Scope(SCOPE.tenantId(),app);
        var original=FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE);var d=original.definition();
        var target=new io.saasforge.fileparsing.core.debug.FileParseDebugTarget(original.kind(),original.profileId(),original.versionId(),original.rowVersion(),original.authorId(),original.originalContentHash(),
                new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(app,d.profileCode(),d.displayName(),d.versionNo(),d.businessHandlerCode(),d.inputPolicy(),d.stages(),d.outputSchema(),d.qualityPolicy(),d.reviewPolicy(),d.retentionPolicy()));
        var stage=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.EXTRACT,"builtin.native-extract","1","local-only-v1",1,false,Map.of());
        var call=new FileParseDebugTechnicalPlan.Call("extract",List.of(401L),stage,null,JSON.createObjectNode(),List.of());
        var inputs=mode==FileParseDebugRecords.Mode.RULE_REPLAY?List.of(new FileParseDebugTechnicalPlan.Input(401L,null,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT,List.of(401L))):List.<FileParseDebugTechnicalPlan.Input>of();
        var technical=new FileParseDebugTechnicalPlan(1,mode,HASH,target.digest(),HASH,
                io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT,JSON.createObjectNode(),List.of(),
                List.of(new FileParseDebugTechnicalPlan.Root("root-a",21L,22L,List.of(401L),inputs,List.of(),List.of(call))));
        var plan=new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,400L,HASH,List.of(401L),target,
                JSON.createObjectNode().set(FileParseDebugTechnicalPlan.KEY,JSON.valueToTree(technical)),List.of());
        var frozen=JSON.valueToTree(Map.of("cases",List.of(new FileParseDebugPlan.Case(0,300L,List.of(plan)))));
        var digest=CanonicalJson.sha256Hex(frozen);
        var run=new FileParseDebugRecords.Run(100L,debugScope,mode,FileParseDebugRecords.RunState.WAITING_NODES,"key",digest,frozen,
                9L,200L,null,0,0,1,0,0,0,0,0,NOW.minusSeconds(1),NOW.plusSeconds(60),null,null,null);
        var item=new FileParseDebugRecords.RunCase(101L,debugScope,100L,0,300L,FileParseDebugRecords.CaseState.WAITING_NODES,1,
                null,null,NOW.plusSeconds(1),null,null,null,null,0,null,null);
        var scope=new FileParseFlowScope(debugScope.tenantId(),app);
        var owner=new FileParseFlowOwner.DebugOwner(scope,100L,101L,FileParseFlowOwner.Side.CANDIDATE,rootCode,
                owningStage,owningStage==FileParseStageCode.EXTRACT?FileParseFlowOwner.Purpose.INITIAL_EXTRACT:FileParseFlowOwner.Purpose.STAGE,
                null,overrideDigest.equals(HASH)?plan.digest():overrideDigest,null);
        var a=new FlowExecutionAuthority(0,1,200L,1,run.deadline(),201L,1,0L,1,HASH,HASH,NOW.plusSeconds(30));
        var lease=new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(scope,1000L),1001L),1002L,1,a,"child-token","async-job:201/attempt:1");
        var flow=new FileParseFlowRuntimeRecords.FlowRunSnapshot(1000L,owner,new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:100",digest),HASH,HASH,
                new FileParseFlowRuntimeRecords.Payload(JSON.createObjectNode(),262144),new FileParseFlowRuntimeRecords.Payload(JSON.createObjectNode(),262144),
                FileParseFlowState.RUNNING,1,0,200L,null,1,run.deadline(),new FileParseFlowRuntimeRecords.Budget(0,0,0),
                new FileParseFlowRuntimeRecords.Requester("SYS_USER",9L,null),"async-job:200",NOW.minusSeconds(1),NOW,0,null,null,null);
        when(repository.findRevision(debugScope,300L)).thenReturn(Optional.of(new FileParseDebugRecords.Revision(300L,debugScope,20L,1,null,400L,
                JSON.createObjectNode(),HASH,"expected",HASH,io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact(),9L,NOW)));
        when(repository.pinnedDependencies(debugScope,FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(
                new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,401L,HASH,"source",0)));
        when(repository.findRun(debugScope,100L)).thenReturn(Optional.of(run));
        when(repository.pageRunCases(debugScope,100L,0,100)).thenReturn(List.of(item));
        return new VerifiedDebugFlowOwner(lease,flow,run,item);
    }
    io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim preclaim(VerifiedDebugFlowOwner child) {
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
        when(node.id()).thenReturn(child.lease().node().nodeId());
        when(node.scope()).thenReturn(child.owner().scope()); when(node.flowRunId()).thenReturn(child.flowRun().id());
        when(node.currentJobId()).thenReturn(child.lease().authority().childJobId());
        return new io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim(child.flowRun(),node,child.debugRun(),child.runCase(),
                child.lease().authority().childJobId(),child.lease().authority().childJobAttempt(),
                "async-job:"+child.lease().authority().childJobId()+"/attempt:"+child.lease().authority().childJobAttempt());
    }

}
