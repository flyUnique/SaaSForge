package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetedInvocationPort;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPureInvocation;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import static io.saasforge.fileparsing.application.toolflow.FileParseFlowControlHarness.JSON;
import static io.saasforge.fileparsing.application.toolflow.FileParseFlowControlHarness.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseFlowPureInvocationTest {
    private final FileParseResourceAdmission resources=mock(FileParseResourceAdmission.class);
    private final FileParseResourceCalls runner=mock(FileParseResourceCalls.class);
    private final FileParseResourcePolicy cpu=new FileParseResourcePolicy(false,Set.of(),"cpu:local",4,2,1000,Duration.ofMinutes(1),Duration.ofSeconds(30));
    private final AtomicInteger executions=new AtomicInteger();
    private record Work(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool tool,
            FileParseToolInput input,AsyncJob job,FileParseFlowNodeLease lease) { }
    private Work work() {
        try(var f=new FileParseFlowControlHarness(FileParseToolFlowTestRuntime.node("inspect","inspect","{}"))) {
            f.settle();var original=f.nodes.values().iterator().next().node();var nodeJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(original);nodeJson.put("currentJobId",99L);
            var node=JSON.treeToValue(nodeJson,FileParseFlowRuntimeRecords.NodeSnapshot.class);
            var command=new SubmitAsyncJobCommand(7L,21L,"file-parsing.flow-node","FILE_PARSE_FLOW_NODE",node.id().toString(),Map.of(),3,"pure-node",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10));
            var job=AsyncJob.create(command,99L,AsyncJobRequester.system(),"fixture",NOW);job.markRunning(NOW);
            var descriptor=FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.NUMERIC_OUTPUT).descriptor();
            FileParseTool tool=new FileParseTool() {
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor() {return descriptor;}
                public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
                    assertThat(context).isInstanceOf(FileParseToolExecutionContext.Pure.class);executions.incrementAndGet();
                    return FileParseToolResult.success(JSON.readTree("{\"nativeTextLength\":1}"));
                }
            };
            var input=new FileParseToolInput(Map.of(),Map.of(),List.of());
            var authority=new FlowExecutionAuthority(f.run.ownerGeneration(),f.run.generation(),f.run.parentJobId(),f.run.executionWindowNo(),f.run.deadline(),99L,1,null,null,
                    CanonicalJson.sha256Hex(JSON.valueToTree(input)),FileParseFlowCompiler.descriptorDigest(descriptor),NOW.plusSeconds(10));
            var lease=new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(f.run.owner().scope(),f.run.id()),node.id()),2001L,1,authority,"token","job:99/attempt:1");
            return new Work(f.run,node,tool,input,job,lease);
        }
    }
    private FileParseResourcePermit permit(Long id) {return new FileParseResourcePermit(id,10L,null,"permit",NOW.plusSeconds(10),NOW.plusSeconds(40));}
    @Test void cpuAdmissionPrecedesTheLogicalClaimAndUsesTheExistingExecutorExactlyOnce() {
        var w=work();var permit=permit(1L);when(resources.tryAcquire(any(),eq(cpu),eq(w.lease.authority().leaseUntil()))).thenReturn(permit);
        when(runner.executeAdmitted(any(),any())).thenAnswer(call->((Supplier<?>)call.getArgument(1)).get());
        var invocations=new FileParseFlowPureInvocation(resources,cpu,runner);
        try(var prepared=invocations.prepare(w.run,w.node,w.tool,w.input,w.job,w.lease.authority().leaseUntil())) {
            assertThat(executions).hasValue(0);assertThat(prepared.input()).isSameAs(w.input);
            assertThat(prepared.execute(w.lease).value().path("nativeTextLength").asInt()).isEqualTo(1);
            assertThatThrownBy(()->prepared.execute(w.lease)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(executions).hasValue(1);verify(resources).release(permit,true);
    }
    @Test void aBorrowedPhysicalClaimOrChangedDeclaredInputCannotExecutePreparedCpuWork() {
        for(String changed:List.of("childJobAttempt","inputDigest")) {
            var w=work();var permit=permit(1L);when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(permit);
            var tree=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(w.lease);
            var authority=(tools.jackson.databind.node.ObjectNode)tree.path("authority");
            if(changed.equals("inputDigest"))authority.put(changed,"c".repeat(64));else authority.put(changed,2);
            var borrowed=JSON.treeToValue(tree,FileParseFlowNodeLease.class);
            try(var prepared=new FileParseFlowPureInvocation(resources,cpu,runner).prepare(w.run,w.node,w.tool,w.input,w.job,w.lease.authority().leaseUntil())) {
                assertThatThrownBy(()->prepared.execute(borrowed)).isInstanceOf(IllegalArgumentException.class);
            }
        }
        assertThat(executions).hasValue(0);
    }
    @Test void deniedCpuAdmissionDoesNotExecuteTheToolOrTakeALogicalAttempt() {
        var w=work();when(resources.tryAcquire(any(),any(),any())).thenThrow(new FileParseResourceWait(NOW.plusSeconds(1)));
        assertThatThrownBy(()->new FileParseFlowPureInvocation(resources,cpu,runner).prepare(w.run,w.node,w.tool,w.input,w.job,w.lease.authority().leaseUntil()))
                .isInstanceOf(FileParseResourceWait.class);assertThat(executions).hasValue(0);
    }
    @Test void anAbandonedCpuOperationKeepsCpuOwnerAndFlowOccupancyUntilTheirOriginalExpiry() {
        var w=work();var cpuPermit=permit(1L);var owner=permit(2L);var flow=permit(3L);
        when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(cpuPermit);
        when(resources.tryAcquireOwner(any(),eq(4),eq(1L),any())).thenReturn(owner);when(resources.tryAcquireFlow(any(),anyInt(),eq(1L),any())).thenReturn(flow);
        when(runner.executeAdmitted(any(),any())).thenThrow(new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_TIMEOUT",true));
        var invocations=new FileParseFlowBudgetedInvocationPort(resources,new FileParseFlowPureInvocation(resources,cpu,runner),4,1);
        try(var prepared=invocations.prepare(w.run,w.node,w.tool,w.input,w.job,w.lease.authority().leaseUntil())) {
            assertThatThrownBy(()->prepared.execute(w.lease)).isInstanceOf(FileParseStageExecutionException.class);
        }
        verify(resources).release(cpuPermit,false);verify(resources).release(owner,false);verify(resources).release(flow,false);
    }
    private static int anyInt() {return org.mockito.ArgumentMatchers.anyInt();}
}
