package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DebugFlowInvocationBindingsTest {
    static final class Fixture {
        final DebugFlowOwnerAdapter owners=mock(DebugFlowOwnerAdapter.class);
        final DebugFlowSourceAccess access=mock(DebugFlowSourceAccess.class);
        final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
        final FileParseFlowTargetBindingPort targets=mock(FileParseFlowTargetBindingPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        final FileParseFlowRuntimeRecords.NodeSnapshot node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
        final AsyncJob job=mock(AsyncJob.class);
        final VerifiedDebugFlowPreclaim current=mock(VerifiedDebugFlowPreclaim.class);
        final FileParseDebugRecords.Run debugRun=mock(FileParseDebugRecords.Run.class);
        final DebugFlowOwnerAdapter.Selected selected;
        final DebugFlowInvocationBindings bindings;
        final io.saasforge.fileparsing.port.toolflow.FileParseTool tool;
        final io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan;
        Fixture(Long app,FileParsePureFlowFixtures installed) {
            var stage=installed.stage(FileParseStageCode.CLEAN,Map.of(),app,"profile");plan=stage.frozenFlow().plan();tool=installed.tools.require("projection.clean","1");
            var base=FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE);var d=base.definition();
            var target=new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),
                    new FileParseProfileDefinition(app,d.profileCode(),d.displayName(),d.versionNo(),d.businessHandlerCode(),d.inputPolicy(),List.of(stage),d.outputSchema(),d.qualityPolicy(),d.reviewPolicy(),d.retentionPolicy()));
            var side=new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,400L,HASH,List.of(401L),target,FileParseDebugCasePlanTest.JSON.createObjectNode(),List.of());
            var extract=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"builtin.native-extract","1","native",1,false,Map.of());
            var root=new FileParseDebugTechnicalPlan.Root("root-a",21L,22L,List.of(401L),List.of(),List.of(),List.of(new FileParseDebugTechnicalPlan.Call("extract",List.of(401L),extract,null,d.outputSchema(),List.of())));
            var scope=new FileParseFlowScope(7L,app);var owner=new FileParseFlowOwner.DebugOwner(scope,100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",FileParseStageCode.CLEAN,FileParseFlowOwner.Purpose.STAGE,null,side.digest(),null);
            selected=new DebugFlowOwnerAdapter.Selected(null,side,root,List.of(target));
            when(run.id()).thenReturn(1000L);when(run.owner()).thenReturn(owner);when(run.planDigest()).thenReturn(plan.digest());when(run.generation()).thenReturn(1L);when(run.ownerGeneration()).thenReturn(0L);when(run.parentJobId()).thenReturn(200L);when(run.deadline()).thenReturn(NOW.plusSeconds(60));when(run.executionWindowNo()).thenReturn(1);
            when(node.scope()).thenReturn(scope);when(node.flowRunId()).thenReturn(1000L);when(node.id()).thenReturn(1001L);when(node.nodePath()).thenReturn("body");
            when(job.jobId()).thenReturn(201L);when(job.attempts()).thenReturn(1);
            when(current.debugRun()).thenReturn(debugRun);when(debugRun.mode()).thenReturn(FileParseDebugRecords.Mode.PARSE_COMPARE);
            when(current.node()).thenReturn(node);when(current.flowRun()).thenReturn(run);when(current.owner()).thenReturn(owner);when(current.jobId()).thenReturn(201L);when(current.jobAttempt()).thenReturn(1);when(current.executionRef()).thenReturn("async-job:201/attempt:1");
            when(owners.prepare(any(),eq(job))).thenReturn(new DebugFlowOwnerAdapter.PreclaimSelection(current,selected));
            var preflight=new DebugFlowSourceAccess.Preflight(current,null,null,List.of(target),null);when(access.preparePreclaim(any(),eq(job))).thenReturn(preflight);
            when(plans.resolve(run)).thenReturn(new FileParseFlowPlanResolver.Resolved(plan,false,false));when(targets.qualify(any(),eq(plan))).thenReturn(plan.targetBindings());
            bindings=new DebugFlowInvocationBindings(owners,access,plans,targets);
        }
    }
    @Test void bothAppsQualifyTheirFrozenToolWithTheActualChildJobBeforeAnyInvocation() {
        try(var installed=new FileParsePureFlowFixtures()) {
            for(Long app:List.of(21L,22L)) {
                var f=new Fixture(app,installed);var result=f.bindings.prepare(f.run,f.node,f.tool,new FileParseToolInput(Map.of(),Map.of(),List.of()),f.job);
                assertThat(result.selected()).isEqualTo(f.selected);assertThat(result.call().tool().code()).isEqualTo("projection.clean");
                var query=org.mockito.ArgumentCaptor.forClass(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.class);verify(f.targets).qualify(query.capture(),eq(f.plan));assertThat(query.getValue().scope()).isEqualTo(io.saasforge.expression.model.ExpressionScopeKey.app(app));
            }
        }
    }
    @Test void selectedToolRejectsUnsupportedActualModeBeforeSourcesTargetsOrExecution() {
        try(var installed=new FileParsePureFlowFixtures()) {
            for(Long app:List.of(21L,22L)) {
                var f=new Fixture(app,installed);
                when(f.debugRun.mode()).thenReturn(FileParseDebugRecords.Mode.RULE_REPLAY);
                var tool=mock(io.saasforge.fileparsing.port.toolflow.FileParseTool.class);
                var descriptor=f.tool.descriptor();
                var restricted=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor(
                        descriptor.code(),descriptor.version(),descriptor.implementationDigest(),descriptor.allowedStages(),descriptor.supportedTargets(),
                        descriptor.inputSchema(),descriptor.parameterSchema(),descriptor.outputSchema(),descriptor.effectClass(),descriptor.resourceLimits(),
                        descriptor.supportedContentFailures(),descriptor.replayContract(),java.util.Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE),
                        descriptor.outputRoles(),descriptor.provenanceContract(),descriptor.retryContract(),descriptor.portGrants());
                when(tool.descriptor()).thenReturn(restricted);
                assertThatThrownBy(()->f.bindings.prepare(f.run,f.node,tool,new FileParseToolInput(Map.of(),Map.of(),List.of()),f.job))
                        .hasMessage("DEBUG_FLOW_TOOL_MODE_UNSUPPORTED");
                org.mockito.Mockito.verifyNoInteractions(f.access,f.plans,f.targets);
            }
        }
    }
    @Test void selectedToolDeclaringBothModesQualifiesBothActualModes() {
        try(var installed=new FileParsePureFlowFixtures()) {
            for(var mode:FileParseDebugRecords.Mode.values()) {
                var f=new Fixture(21L,installed);when(f.debugRun.mode()).thenReturn(mode);
                assertThat(f.bindings.prepare(f.run,f.node,f.tool,new FileParseToolInput(Map.of(),Map.of(),List.of()),f.job).selected()).isEqualTo(f.selected);
            }
        }
    }
    @Test void nodeParameterPlanAndPhysicalChildDriftFailBeforeAnExecutorCanUseTheBinding() {
        try(var installed=new FileParsePureFlowFixtures()) {
            for(String drift:List.of("node","parameters","plan","job")) {
                var f=new Fixture(21L,installed);var input=new FileParseToolInput(Map.of(),drift.equals("parameters")?Map.of("unexpected",true):Map.of(),List.of());
                if(drift.equals("node"))when(f.node.nodePath()).thenReturn("missing");
                if(drift.equals("plan"))when(f.run.planDigest()).thenReturn(HASH);
                if(drift.equals("job"))when(f.current.jobAttempt()).thenReturn(2);
                assertThatThrownBy(()->f.bindings.prepare(f.run,f.node,f.tool,input,f.job)).hasMessage("DEBUG_FLOW_BINDING_INVALID");
            }
        }
    }
}
