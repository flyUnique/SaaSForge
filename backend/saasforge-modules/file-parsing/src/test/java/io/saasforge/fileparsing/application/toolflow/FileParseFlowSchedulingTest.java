package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation;
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowSchedulingTest {
    @Test void anEarlyPhysicalRetryKeepsTheDurableNodeWaitInsteadOfAcknowledgingTheJob() {
        try(var f=new FileParseFlowControlHarness(node("inspect","inspect","{}"))) {
            f.settle();var n=f.nodes.values().iterator().next().node();var run=f.run;
            var runs=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class);
            var nodes=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository.class);
            var runtime=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository.class);
            var waiting=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NodeSnapshot.class);
            org.mockito.Mockito.when(waiting.currentJobId()).thenReturn(99L);
            org.mockito.Mockito.when(waiting.state()).thenReturn(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState.WAITING_RETRY);
            org.mockito.Mockito.when(waiting.nextRunAt()).thenReturn(FileParseFlowControlHarness.NOW.plusSeconds(5));
            org.mockito.Mockito.when(runs.find(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Optional.of(run));
            org.mockito.Mockito.when(runs.currentWindow(org.mockito.ArgumentMatchers.any())).thenReturn(
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow(run.ownerGeneration(),run.parentJobId(),run.activeReceiptId(),run.executionWindowNo(),run.deadline(),null,null,run.executionRef()));
            org.mockito.Mockito.when(nodes.find(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Optional.of(waiting));
            org.mockito.Mockito.when(runtime.loadForChild(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenThrow(new AssertionError("early delivery must preserve the durable wait"));
            var command=new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,21L,FileParseFlowNodeAsyncJobHandler.JOB_TYPE,"FILE_PARSE_FLOW_NODE",n.id().toString(),
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload(run.id(),n.id()).toPayload(),3,"early-retry",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(5));
            var job=io.saasforge.asynctask.core.AsyncJob.create(command,99L,io.saasforge.asynctask.core.AsyncJobRequester.system(),"fixture",FileParseFlowControlHarness.NOW);job.markRunning(FileParseFlowControlHarness.NOW);
            var service=new FileParseFlowNodeExecutionService(runs,nodes,org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository.class),runtime,
                    org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class),org.mockito.Mockito.mock(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry.class),
                    io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.pure(),java.time.Clock.fixed(FileParseFlowControlHarness.NOW,java.time.ZoneOffset.UTC),(ref,authority) -> {});
            var result=service.execute(7L,21L,n.id(),job);
            assertThat(result.outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.RESCHEDULE);
            assertThat(result.nextRunAt()).isEqualTo(waiting.nextRunAt());
        }
    }
    @Test void submissionKeepsTheAbsoluteFlowDeadlineWhenTheClockAdvancesBetweenCalls() {
        try (var f = new FileParseFlowControlHarness(node("inspect","inspect","{}"))) {
            f.settle();
            var repository = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
            org.mockito.Mockito.when(repository.findByIdempotencyKey(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                    .thenReturn(java.util.Optional.empty());
            var ticks = new java.util.concurrent.atomic.AtomicInteger();
            java.time.Clock clock = new java.time.Clock() {
                public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
                public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
                public java.time.Instant instant() { return FileParseFlowControlHarness.NOW.plusMillis(ticks.incrementAndGet()); }
            };
            var trigger = io.saasforge.fileparsing.support.FileParseToolFlowFixtures.controlledThreadTrigger(job -> { });
            var jobs = new io.saasforge.asynctask.core.AsyncJobService(repository,() -> 7001L,clock,trigger);
            var submission = new io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeJobSubmission(jobs,clock);
            submission.ensureNodeJob(f.run,f.nodes.values().iterator().next().node());
            var captured = org.mockito.ArgumentCaptor.forClass(io.saasforge.asynctask.core.AsyncJob.class);
            org.mockito.Mockito.verify(repository).insert(captured.capture());
            assertThat(captured.getValue().timeoutAt()).isEqualTo(f.run.deadline());
            assertThat(captured.getValue().triggerMode()).isEqualTo(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD);
        }
    }
    @Test void childUsesOnlyAcceptedLexicalInputsAndDoesNotEvaluateAnExpressionAgain() {
        try(var f=new FileParseFlowControlHarness(FileParseToolFlowTestRuntime.sequence(node("inspect","inspect","{}"),node("decide","decide","{\"accepted\":"+FileParseToolFlowTestRuntime.EVAL+"}")))) {
            f.settle();f.succeed("inspect","{\"nativeTextLength\":100}");f.settle();
            var active=f.activeTools().getFirst();var prepared=new FileParseFlowToolPreparation().resolve(f.run,f.plan,f.facts(),f.nodes.get(active.instanceKey()).node());
            assertThat(prepared.input().values()).containsEntry("accepted",true);assertThat(prepared.input().artifacts()).isEmpty();
            assertThat(f.nativeRuntime.evaluations).hasValue(1);f.evaluations.clear();
            assertThatThrownBy(() -> new FileParseFlowToolPreparation().resolve(f.run,f.plan,f.facts(),f.nodes.get(active.instanceKey()).node())).hasMessage("FLOW_INPUT_EVALUATION_PENDING");
            assertThat(f.nativeRuntime.evaluations).hasValue(1);
        }
    }
    @Test void twoDynamicChildrenBindTheirOwnManifestItem() {
        String schema="{\"type\":\"object\",\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":2,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"properties\":{\"number\":{\"type\":\"number\"}},\"required\":[\"number\"],\"additionalProperties\":false}}},\"required\":[\"pages\"],\"additionalProperties\":false}";
        String body="{\"type\":\"FOREACH\",\"id\":\"pages\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},\"parallelism\":2,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":"+node("number","number","{\"value\":{\"type\":\"REFERENCE\",\"from\":\"ITEM\",\"pointer\":\"/number\"}}")+"}";
        try(var f=new FileParseFlowControlHarness(body,schema,"{\"pages\":[{\"number\":1},{\"number\":2}]}")) {
            f.manifest("pages",List.of("file-a/1","file-b/1"),List.of("{\"number\":1}","{\"number\":2}"));f.settle();
            var values=f.activeTools().stream().map(a -> new FileParseFlowToolPreparation().resolve(f.run,f.plan,f.facts(),f.nodes.get(a.instanceKey()).node()).input().values().get("value").toString()).toList();
            assertThat(values).containsExactly("1","2");
        }
    }
    @Test void numericNodeIdsInJobPayloadNeverReachTheExecutionService() {
        var service=org.mockito.Mockito.mock(FileParseFlowNodeExecutionService.class);var handler=new FileParseFlowNodeAsyncJobHandler(service);
        var command=new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,21L,FileParseFlowNodeAsyncJobHandler.JOB_TYPE,"FILE_PARSE_FLOW_NODE","10",
                Map.of("schemaVersion","file-parse-flow-node/v1","flowRunId","1","nodeId",10),1,"bad-node-payload",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(1));
        var job=io.saasforge.asynctask.core.AsyncJob.create(command,99L,io.saasforge.asynctask.core.AsyncJobRequester.system(),"fixture",FileParseFlowControlHarness.NOW);
        var result=handler.handle(job);assertThat(result.outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.FAILED);assertThat(result.retryable()).isFalse();
        org.mockito.Mockito.verifyNoInteractions(service);
    }
}
