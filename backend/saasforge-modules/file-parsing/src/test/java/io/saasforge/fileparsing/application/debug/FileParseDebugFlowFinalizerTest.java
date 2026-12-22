package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseDebugFlowFinalizerTest {
    @Test void allGraphsAreProvenBeforeGoldenAssertionsAndPublicationAndAProofFailurePublishesNothing() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var fixture=new FileParseDebugFlowFixture();var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
            var run=child.debugRun();var repository=fixture.repository;
            var itemJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.runCase());
            itemJson.put("state","RUNNING");itemJson.put("leaseToken","finalize-token");itemJson.put("leaseUntil",NOW.plusSeconds(30).toString());
            var item=JSON.treeToValue(itemJson,FileParseDebugRecords.RunCase.class);
            var finalized=new FileParseDebugRepository.CaseFinalizeLease(new FileParseDebugRecords.Lease(item,run.generation()),2);
            var parent=mock(io.saasforge.asynctask.core.AsyncJob.class);when(parent.jobId()).thenReturn(run.asyncJobId());when(parent.attempts()).thenReturn(2);
            var owners=mock(FileParseDebugExecutionOwner.class);when(owners.requireParent(parent)).thenReturn(run);when(owners.requireActive(any())).thenReturn(run);
            var supervision=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),item.runCaseId(),run.generation(),1,1,run.deadline(),List.of(child.lease().node().run()));
            when(repository.flowSupervision(run.scope(),run.runId(),item.runCaseId())).thenReturn(Optional.of(supervision));when(repository.flowDrained(supervision)).thenReturn(true);
            var plan=runtime.compiler.compile(request(node("inspect","inspect","{}")));
            var value=JSON.valueToTree(Map.of("nativeTextLength",7));var input=JSON.createObjectNode();
            var proof=new FileParseFlowProof(1,child.owner(),child.flowRun().id(),plan.digest(),CanonicalJson.sha256Hex(input),CanonicalJson.sha256Hex(value),List.of(),List.of(),List.of());
            var verified=new VerifiedFlowResult(proof,plan,FileParseToolResult.success(value),input);
            var flowJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.flowRun());flowJson.put("state","SUCCEEDED");
            flowJson.put("planDigest",plan.digest());flowJson.put("inputDigest",proof.inputDigest());flowJson.put("resultDigest",proof.outputDigest());
            var flow=JSON.treeToValue(flowJson,FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
            var flows=mock(FileParseFlowRunRepository.class);
            when(flows.debugCase(child.owner().scope(),run.runId(),item.runCaseId(),0,100)).thenReturn(List.of(flow));
            when(flows.find(child.lease().node().run())).thenReturn(Optional.of(flow));
            var proofs=mock(FileParseFlowProofVerifier.class);var order=new java.util.ArrayList<String>();
            when(proofs.prove(child.owner(),child.lease().node().run())).thenAnswer(call -> {order.add("prove");return verified;});
            var outputs=mock(FileParseDebugOutputService.class);
            when(outputs.readExpected(any(),org.mockito.ArgumentMatchers.anyInt())).thenAnswer(call -> {order.add("expected");return JSON.writeValueAsBytes(value);});
            var prepared=mock(FileParseDebugOutputService.Prepared.class);
            when(outputs.prepare(any(),any(),any(),org.mockito.ArgumentMatchers.anyInt())).thenAnswer(call -> {order.add("prepare");return prepared;});
            org.mockito.Mockito.doAnswer(call -> {order.add("publish");call.getArgument(3,Runnable.class).run();return null;})
                    .when(outputs).publish(org.mockito.ArgumentMatchers.eq(prepared),org.mockito.ArgumentMatchers.eq(FileParseDebugRecords.CaseState.PASS),org.mockito.ArgumentMatchers.isNull(),any());
            var evaluation=new FileParseDebugEvaluation(new FileParseGoldenComparator(),JSON);
            var finalizer=new FileParseDebugFlowFinalizer(repository,owners,flows,proofs,outputs,evaluation,(execution,selected,results) -> {
                order.add("outcomes");assertThat(results.get(FileParseDebugPlan.Side.CANDIDATE)).containsExactly(verified);
                return Map.of(FileParseDebugPlan.Side.CANDIDATE,new FileParseDebugOutcome("COMPLETE_SELECTED_ROOTS",List.of(
                        new FileParseDebugOutcome.Candidate("root-a",21L,List.of("artifact:401"),value,JSON.createArrayNode())),List.of(),List.of(),new FileParseGoldenComparator.Counts(1,1)));
            },JSON,Clock.fixed(NOW,ZoneOffset.UTC));
            finalizer.finish(finalized,parent);
            assertThat(order).containsExactly("prove","outcomes","expected","prepare","publish");
            order.clear();clearInvocations(outputs);
            org.mockito.Mockito.doThrow(new IllegalArgumentException("FLOW_PROOF_INVALID")).when(proofs).prove(child.owner(),child.lease().node().run());
            assertThatThrownBy(() -> finalizer.finish(finalized,parent)).hasMessage("FLOW_PROOF_INVALID");
            verifyNoInteractions(outputs);assertThat(order).isEmpty();
            when(parent.attempts()).thenReturn(3);
            assertThatThrownBy(() -> finalizer.finish(finalized,parent)).hasMessage("DEBUG_FLOW_FINALIZE_PARENT_CHANGED");
            verifyNoInteractions(outputs);
        }
    }
}
