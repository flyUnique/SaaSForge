package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativePlanResolver;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class FileParseFlowNativePlanResolverTest {
    @Test void exactRetainedVersionRemainsReadableAfterRetirementAndNeverSelectsLatest() {
        try(var fixture=new FileParsePureFlowFixtures()) {
            var stage=fixture.stage(FileParseStageCode.CLEAN,Map.of(),10L,"profile");var plan=stage.frozenFlow().plan();
            var profiles=mock(FileParseProfileRepository.class);var debug=mock(FileParseDebugRepository.class);
            var profile=mock(FileParseProfileVersion.class);
            when(profile.appId()).thenReturn(10L);when(profile.profileVersionId()).thenReturn(500L);
            when(profile.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);when(profile.stageConfig()).thenReturn(List.of(stage));
            when(profiles.findVersionById(10L,500L)).thenReturn(Optional.of(profile));
            var run=run(plan,10L);
            assertThat(new FileParseFlowNativePlanResolver(profiles,debug).resolve(run).plan()).isEqualTo(plan);
            verify(profiles,never()).findCurrentPublishedVersion(any(),any());
        }
    }
    @Test void aPortReturningAnotherAppsVersionOrAnotherPlanCannotBroadenTheOriginalOwner() {
        try(var fixture=new FileParsePureFlowFixtures()) {
            var stage=fixture.stage(FileParseStageCode.CLEAN,Map.of(),10L,"profile");var plan=stage.frozenFlow().plan();
            var profiles=mock(FileParseProfileRepository.class);var profile=mock(FileParseProfileVersion.class);
            when(profile.appId()).thenReturn(10L);when(profile.profileVersionId()).thenReturn(500L);
            when(profile.status()).thenReturn(FileParseProfileVersion.Status.PUBLISHED);when(profile.stageConfig()).thenReturn(List.of(stage));
            when(profiles.findVersionById(20L,500L)).thenReturn(Optional.of(profile));
            when(profiles.findVersionById(10L,500L)).thenReturn(Optional.of(profile));
            var resolver=new FileParseFlowNativePlanResolver(profiles,mock(FileParseDebugRepository.class));
            assertThatThrownBy(()->resolver.resolve(run(plan,20L))).hasMessage("FLOW_FROZEN_DEFINITION_UNAVAILABLE");
            var changed=run(plan,10L);when(changed.planDigest()).thenReturn("f".repeat(64));
            assertThatThrownBy(()->resolver.resolve(changed)).hasMessage("FLOW_PLAN_DRIFT");
        }
    }

    @Test void debugPlanComesFromTheExactFrozenRunCaseSideAndRootIncludingPrivateDrafts() {
        try(var fixture=new FileParsePureFlowFixtures()) {
            var json=JsonContractSupport.strictMapper();var hash="a".repeat(64);
            var stage=fixture.stage(FileParseStageCode.CLEAN,Map.of(),10L,"private-profile");
            var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,"private-profile","Private",1,"handler",
                    new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.InputPolicy(java.util.Set.of("image/png"),1024,1,1024),
                    List.of(stage),json.createObjectNode(),new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.QualityPolicy(0),
                    new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.ReviewPolicy(true),
                    new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.RetentionPolicy(1));
            var target=new io.saasforge.fileparsing.core.debug.FileParseDebugTarget(io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.DRAFT_SNAPSHOT,
                    499L,500L,2L,9L,hash,definition);
            var extraction=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"builtin.native-extract","1","local-only-v1",1,false,Map.of());
            var call=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Call("extract",List.of(501L),extraction,null,json.createObjectNode(),List.of());
            var technical=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan(1,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE,
                    hash,target.digest(),hash,io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT,json.createObjectNode(),List.of(stage),
                    List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Root("root-a",null,null,List.of(501L),List.of(),List.of(),List.of(call))));
            var side=new io.saasforge.fileparsing.core.debug.FileParseDebugPlan(io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,
                    100L,hash,List.of(501L),target,json.createObjectNode().set("technicalPlan",json.valueToTree(technical)),List.of());
            var frozen=json.valueToTree(Map.of("cases",List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Case(0,720L,List.of(side)))));
            var digest=io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen);
            var scope=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L);
            var nativeRun=mock(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run.class);
            when(nativeRun.scope()).thenReturn(scope);when(nativeRun.runId()).thenReturn(700L);when(nativeRun.frozenDefinition()).thenReturn(frozen);
            when(nativeRun.frozenDigest()).thenReturn(digest);when(nativeRun.caseCount()).thenReturn(1);
            var item=mock(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase.class);
            when(item.scope()).thenReturn(scope);when(item.runId()).thenReturn(700L);when(item.runCaseId()).thenReturn(710L);when(item.revisionId()).thenReturn(720L);
            var revision=mock(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision.class);
            when(revision.scope()).thenReturn(scope);
            when(revision.revisionId()).thenReturn(720L);when(revision.sourceRequestId()).thenReturn(100L);when(revision.sourceDigest()).thenReturn(hash);
            var debug=mock(FileParseDebugRepository.class);when(debug.findRun(scope,700L)).thenReturn(Optional.of(nativeRun));
            when(debug.pageRunCases(scope,700L,0,100)).thenReturn(List.of(item));when(debug.findRevision(scope,720L)).thenReturn(Optional.of(revision));
            var flow=run(stage.frozenFlow().plan(),10L);
            when(flow.owner()).thenReturn(new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,10L),700L,710L,FileParseFlowOwner.Side.CANDIDATE,
                    "root-a",FileParseStageCode.CLEAN,FileParseFlowOwner.Purpose.STAGE,null,side.digest(),null));
            when(flow.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",digest));
            var resolver=new FileParseFlowNativePlanResolver(mock(FileParseProfileRepository.class),debug);
            assertThat(resolver.resolve(flow).plan()).isEqualTo(stage.frozenFlow().plan());
            when(revision.scope()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,20L));
            assertThatThrownBy(()->resolver.resolve(flow)).hasMessage("DEBUG_FROZEN_PLAN_INVALID");
            when(revision.scope()).thenReturn(scope);
            when(item.runId()).thenReturn(701L);
            assertThatThrownBy(()->io.saasforge.fileparsing.core.debug.FileParseDebugPlan.frozenCase(nativeRun,item,revision)).hasMessage("DEBUG_FROZEN_PLAN_INVALID");
            assertThatThrownBy(()->resolver.resolve(flow)).hasMessage("FLOW_FROZEN_DEFINITION_UNAVAILABLE");
            when(item.runId()).thenReturn(700L);
            when(flow.owner()).thenReturn(new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,10L),700L,710L,FileParseFlowOwner.Side.BASELINE,
                    "root-a",FileParseStageCode.CLEAN,FileParseFlowOwner.Purpose.STAGE,null,side.digest(),null));
            assertThatThrownBy(()->resolver.resolve(flow)).hasMessage("FLOW_FROZEN_DEFINITION_UNAVAILABLE");
        }
    }

    private static FileParseFlowRuntimeRecords.FlowRunSnapshot run(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan,Long app) {
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),100L,FileParseStageCode.CLEAN));
        when(run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null));
        when(run.planDigest()).thenReturn(plan.digest());
        var header=Map.of("compilerVersion",plan.compilerVersion(),"definitionDigest",plan.definition().digest(),"limits",plan.limits(),
                "tools",plan.tools(),"inputSchema",plan.inputSchema(),"targetBindings",plan.targetReferences());
        when(run.planSnapshot()).thenReturn(new FileParseFlowRuntimeRecords.Payload(JsonContractSupport.strictMapper().valueToTree(header),262144));
        return run;
    }
}
