package io.saasforge.fileparsing.application.debug;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.SCOPE;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugFrozenFlowPlanTest {
    @Test void goldenPlanPreservesTheServerVerifiedGraphInsteadOfResolvingItAsALegacyExtractor() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var request=request(node("inspect","inspect","{}"));
            var schema=new FileParseFlowStageSchema("test.extract","1",HASH,FileParseStageCode.EXTRACT,request.inputSchema(),
                    new FileParseFlowPortSchema(JSON.readTree(FileParseToolFlowTestRuntime.NUMERIC_OUTPUT)));
            var admission=new FileParseFlowPublicationAdmission(runtime.compiler,selected -> selected==FileParseStageCode.EXTRACT?schema:new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas().require(selected),(stage,target,plan) -> {},
                    new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of()));
            var stage=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"flow.extract","1","local-only-v1",1,false,
                    Map.of("flow",request.definition().toJson()));
            var businessGraph=JSON.readTree("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"business","steps":[],"yield":{"type":"CONSTANT","value":{}}}}
                """);
            var business=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.BUSINESS_MATCH,"flow.business-match","1","local-only-v1",1,false,Map.of("flow",businessGraph));
            var original=FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE);
            var definition=original.definition();
            var unfrozen=new FileParseDebugTarget(original.kind(),original.profileId(),original.versionId(),0,null,HASH,
                    new FileParseProfileDefinition(definition.appId(),definition.profileCode(),definition.displayName(),definition.versionNo(),definition.businessHandlerCode(),
                            definition.inputPolicy(),List.of(stage,business),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy()));
            var frozen=admission.freeze(unfrozen.definition());
            stage=frozen.stages().getFirst();
            var binding=stage.frozenFlow();
            var target=new FileParseDebugTarget(unfrozen.kind(),unfrozen.profileId(),unfrozen.versionId(),0,null,HASH,frozen);
            var selection=new FileParseDebugSourceSelection(400L,List.of(new FileParseDebugSourceSelection.Root(null,null,List.of(401L),List.of())));
            var manifest=JSON.valueToTree(Map.of("selection",selection,"roots",List.of(),"preprocess",List.of(),"media",List.of(),"dependencies",List.of()));
            var source=new FileParseVerifiedDebugSource(SCOPE,selection,FileParseDebugRecords.Mode.PARSE_COMPARE,"PARTIAL_DEBUG","PINNED",
                    List.of(),List.of(),List.of(),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
            var ai=io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies.providerFree(
                    new io.saasforge.fileparsing.config.FileParsingProperties().getAi()).freeze(SCOPE,target,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of());
            var planner=new FileParseDebugTechnicalPlanner(FileParseProjectionTransformRegistry.builtins(JSON),new FileParsePreprocessRegistry(List.of()),
                    OcrExecutionProfileRegistry.empty(),JSON).withFlowAdmission(admission);
            var plan=planner.prepare(source,target,FileParseDebugRecords.Mode.PARSE_COMPARE,ai);
            assertThat(plan.stages()).containsExactly(stage);
            assertThat(target.definition().stages().get(1).frozenFlow()).isNotNull();
            assertThat(target.definition().stages().get(1).stageCode()).isEqualTo(FileParseStageCode.BUSINESS_MATCH);
            assertThat(plan.roots().getFirst().calls()).hasSize(1);
            assertThat(plan.roots().getFirst().calls().getFirst().extraction().frozenFlow()).isEqualTo(binding);
            assertThat(plan.roots().getFirst().calls().getFirst().routes()).isEmpty();
            assertThat(runtime.evaluations).hasValue(0);
            startsTheWholeFrontierBeforeSuspending(target,plan,admission,source);
            var unavailable=new FileParseDebugTechnicalPlanner(FileParseProjectionTransformRegistry.builtins(JSON),new FileParsePreprocessRegistry(List.of()),
                    OcrExecutionProfileRegistry.empty(),JSON);
            assertThatThrownBy(() -> unavailable.prepare(source,target,FileParseDebugRecords.Mode.PARSE_COMPARE,ai))
                    .hasMessage("FILE_PARSE_DEBUG_FLOW_ADMISSION_UNAVAILABLE");
        }
    }
    private static void startsTheWholeFrontierBeforeSuspending(FileParseDebugTarget target,
            io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan technical,FileParseFlowPublicationAdmission admission,FileParseVerifiedDebugSource source) {
        var side=new io.saasforge.fileparsing.core.debug.FileParseDebugPlan(io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,
                400L,source.sourceDigest(),List.of(401L),target,JSON.createObjectNode().set("technicalPlan",JSON.valueToTree(technical)),List.of());
        var definition=JSON.valueToTree(Map.of("cases",List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Case(0,300L,List.of(side)))));
        var run=new FileParseDebugRecords.Run(100L,SCOPE,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.RunState.RUNNING,"key",
                CanonicalJson.sha256Hex(definition),definition,9L,200L,null,0,0,1,0,0,0,0,0,FileParseDebugCasePlanTest.NOW,FileParseDebugCasePlanTest.NOW.plusSeconds(60),null,null,null);
        var item=new FileParseDebugRecords.RunCase(101L,SCOPE,100L,0,300L,FileParseDebugRecords.CaseState.RUNNING,1,"case-token",
                run.deadline(),null,null,null,null,null,0,null,null);
        var lease=new FileParseDebugRecords.Lease(item,0);
        var execution=new FileParseDebugExecution(SCOPE,100L,101L,200L,0,1,"case-token",3);
        var repository=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseDebugRepository.class);
        var owners=org.mockito.Mockito.mock(FileParseDebugExecutionOwner.class);
        var outputs=org.mockito.Mockito.mock(FileParseDebugOutputService.class);
        var sources=org.mockito.Mockito.mock(FileParseDebugSourceService.class);
        var flows=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class);
        var parent=org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJob.class);
        org.mockito.Mockito.when(parent.jobId()).thenReturn(200L);org.mockito.Mockito.when(parent.attempts()).thenReturn(3);
        org.mockito.Mockito.when(owners.requireParent(parent)).thenReturn(run);org.mockito.Mockito.when(owners.requireActive(execution)).thenReturn(run);
        org.mockito.Mockito.when(owners.lockActive(execution)).thenReturn(run);
        var revision=new FileParseDebugRecords.Revision(300L,SCOPE,20L,1,null,400L,JSON.createObjectNode(),source.sourceDigest(),"expected",HASH,
                io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact(),9L,FileParseDebugCasePlanTest.NOW);
        org.mockito.Mockito.when(repository.findRevision(SCOPE,300L)).thenReturn(java.util.Optional.of(revision));
        org.mockito.Mockito.when(repository.lockCase(SCOPE,20L)).thenReturn(java.util.Optional.of(org.mockito.Mockito.mock(FileParseDebugRecords.CaseRecord.class)));
        org.mockito.Mockito.when(outputs.material(run,101L)).thenReturn(new FileParseDebugOutputService.Material(run,item,revision,source,List.of(target)));
        var order=new java.util.ArrayList<String>();
        org.mockito.Mockito.when(flows.freeze(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    var owner=call.getArgument(0,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner.class);
                    var window=call.getArgument(3,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow.class);
                    assertThat(owner.sidePlanDigest()).isEqualTo(side.digest());assertThat(owner.rootCode()).isEqualTo("input");
                    assertThat(window.supervisionAttempt()).isOne();assertThat(window.executionRef()).isEqualTo("async-job:200/attempt:3");
                    order.add("freeze");
                    var frozen=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
                    org.mockito.Mockito.when(frozen.id()).thenReturn(1000L);return frozen;
                });
        org.mockito.Mockito.when(repository.suspendCaseForFlow(org.mockito.ArgumentMatchers.eq(lease),org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();order.add("suspend");
                    return new io.saasforge.fileparsing.port.FileParseDebugRepository.DebugFlowSupervision(SCOPE,100L,101L,0,1,1,run.deadline(),call.getArgument(1));
                });
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction(){return new Object();}
            @Override protected void doBegin(Object value,org.springframework.transaction.TransactionDefinition config){}
            @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus value){order.add("commit");}
            @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus value){order.add("rollback");}
        });
        var starter=new FileParseDebugFlowStarter(repository,owners,outputs,sources,flows,admission,tx,
                java.time.Clock.fixed(FileParseDebugCasePlanTest.NOW,java.time.ZoneOffset.UTC));
        var slot=new FileParseDebugFlowStarter.Slot(side.selection(),"input",FileParseStageCode.EXTRACT,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,JSON.createObjectNode());
        var actualSupervision=starter.start(lease,parent,List.of(slot));
        assertThat(actualSupervision.flowRefs()).hasSize(1);
        assertThat(order).containsExactly("freeze","suspend","commit");
        org.mockito.Mockito.verify(sources).requireMetadataFreshExecutionInTransaction(SCOPE,9L,execution.executionReference(),source,List.of(target));
        order.clear();
        assertThatThrownBy(() -> starter.start(lease,parent,List.of(slot,slot))).hasMessage("DEBUG_FLOW_FRONTIER_INVALID");
        assertThat(order).isEmpty();
        var programStarter=org.mockito.Mockito.mock(FileParseDebugFlowStarter.class);
        org.mockito.Mockito.when(programStarter.start(org.mockito.ArgumentMatchers.eq(lease),org.mockito.ArgumentMatchers.eq(parent),org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> {
                    List<FileParseDebugFlowStarter.Slot> selectedSlots=call.getArgument(2);
                    assertThat(selectedSlots).containsExactly(slot);return actualSupervision;
                });
        var proofs=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class);
        var finalizer=org.mockito.Mockito.mock(FileParseDebugFlowFinalizer.class);
        var program=new FileParseDebugFlowCaseProgram(repository,owners,flows,proofs,programStarter,finalizer,
                (current,selected,root,stage,previous) -> {
                    assertThat(current).isEqualTo(execution);assertThat(selected.selection()).isEqualTo(side.selection());
                    assertThat(root.rootCode()).isEqualTo("input");assertThat(stage).isEqualTo(target.definition().stages().getFirst());assertThat(previous).isEmpty();
                    return JSON.createObjectNode();
                });
        assertThat(program.start(lease,parent)).contains(actualSupervision);
        org.mockito.Mockito.verifyNoInteractions(proofs,finalizer);
        var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,10L),100L,101L,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Side.CANDIDATE,"input",FileParseStageCode.EXTRACT,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,side.digest(),null);
        var graphPlan=target.definition().stages().getFirst().frozenFlow().plan();var graphInput=JSON.createObjectNode();var value=JSON.valueToTree(Map.of("nativeTextLength",7));
        var graph=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot(1000L,owner,
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionReference(
                        io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:100",run.frozenDigest()),
                graphPlan.digest(),CanonicalJson.sha256Hex(graphInput),new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Payload(JSON.createObjectNode(),262144),
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Payload(graphInput,262144),
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.SUCCEEDED,1,0,200L,null,1,run.deadline(),
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Budget(0,0,0),
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Requester("SYS_USER",9L,null),"async-job:200/attempt:3",
                FileParseDebugCasePlanTest.NOW,FileParseDebugCasePlanTest.NOW,1,CanonicalJson.sha256Hex(value),null,null);
        org.mockito.Mockito.when(flows.debugCase(owner.scope(),100L,101L,0,100)).thenReturn(List.of(graph));
        var proof=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1,owner,1000L,graphPlan.digest(),graph.inputDigest(),graph.resultDigest(),List.of(),List.of(),List.of());
        org.mockito.Mockito.when(proofs.prove(owner,new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(owner.scope(),1000L)))
                .thenReturn(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(proof,graphPlan,
                        io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(value),graphInput));
        var actualFinalize=new io.saasforge.fileparsing.port.FileParseDebugRepository.CaseFinalizeLease(lease,3);
        program.finish(actualFinalize,parent);
        org.mockito.Mockito.verify(finalizer).finish(actualFinalize,parent);
        org.mockito.Mockito.verify(programStarter,org.mockito.Mockito.times(1)).start(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyList());
    }
}
