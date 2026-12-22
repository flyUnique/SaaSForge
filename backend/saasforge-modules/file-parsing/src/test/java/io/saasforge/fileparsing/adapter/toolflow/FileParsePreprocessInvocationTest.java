package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessInvocation;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Invocation/admission boundary only; native execution and publication have separate real SQL coverage. */
class FileParsePreprocessInvocationTest {
    private static final String HASH="a".repeat(64);
    private final Instant deadline=Instant.parse("2026-10-31T01:00:00Z");
    private final PdfInspectTool tool=new PdfInspectTool();
    private final FileParseResourceAdmission resources=mock(FileParseResourceAdmission.class);
    private final FileParseArtifactPort files=mock(FileParseArtifactPort.class);
    private final FileParseFlowNativeCallService calls=mock(FileParseFlowNativeCallService.class);
    private final FileParseFlowRuntimeRecords.FlowRunSnapshot run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
    private final FileParseFlowRuntimeRecords.NodeSnapshot node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
    private final AsyncJob job=mock(AsyncJob.class);
    private final FileParseArtifact source=mock(FileParseArtifact.class);
    private final FileParseToolInput input=new FileParseToolInput(Map.of("source",Map.of("artifactId","31","checksumSha256",HASH)),Map.of(),List.of());
    private final FileParseResourcePolicy policy=new FileParseResourcePolicy(false,Set.of(),"cpu:preprocess",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
    private FileParsePreprocessInvocation invocation;
    @BeforeEach void setup() {
        var scope=new FileParseFlowScope(7L,10L);
        when(run.id()).thenReturn(11L);when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(scope,100L,FileParseStageCode.PREPROCESS));when(run.deadline()).thenReturn(deadline);
        when(node.id()).thenReturn(12L);when(node.scope()).thenReturn(scope);when(node.flowRunId()).thenReturn(11L);when(node.currentJobId()).thenReturn(901L);
        when(job.jobId()).thenReturn(901L);when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(10L);when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(1);
        when(source.tenantId()).thenReturn(7L);when(source.sourceAppId()).thenReturn(10L);when(source.requestId()).thenReturn(100L);
        when(source.artifactId()).thenReturn(31L);when(source.checksumSha256()).thenReturn(HASH);
        var operation=mock(FileParsePreprocessOperation.class);when(operation.identity()).thenReturn(tool.operation());
        invocation=new FileParsePreprocessInvocation((r,n,t,i) -> new FileParsePreprocessInvocation.Binding(source,null,0,i.parameters(),new FileParseFlowPreprocessBudget(1024,10000)),
                calls,mock(FileParseFlowPreprocessRepository.class),mock(FileParseFlowArtifactAuthorityPort.class),files,mock(ProductionFlowArtifactAdapter.class),
                new FileParsePreprocessRegistry(List.of(operation)),resources,policy,mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class));
        when(resources.tryAcquire(any(),eq(policy),eq(deadline))).thenAnswer(call -> new FileParseResourcePermit(21L,22L,call.getArgument(0),"permit-token",deadline,deadline));
    }
    @Test void admitsCpuBeforeClaimAndReleasesAnUnexecutedPreparedInvocation() {
        try(var prepared=invocation.prepare(run,node,tool,input,job,deadline)) {
            assertThat(prepared.input().artifacts()).containsExactly(source);
            verifyNoInteractions(files,calls);
        }
        verify(resources).release(any(),eq(true));verifyNoInteractions(files,calls);
    }
    @Test void aPreparedInvocationCannotBorrowAnotherPhysicalChildAttempt() {
        var lease=mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease.class);
        when(lease.node()).thenReturn(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(new FileParseFlowScope(7L,10L),11L),12L));
        var borrowed=mock(io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority.class);
        when(borrowed.childJobId()).thenReturn(901L);when(borrowed.childJobAttempt()).thenReturn(2);when(borrowed.leaseUntil()).thenReturn(deadline);when(lease.authority()).thenReturn(borrowed);
        try(var prepared=invocation.prepare(run,node,tool,input,job,deadline)) {
            assertThatThrownBy(()->prepared.execute(lease)).isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_PREPROCESS_INVOCATION_ORIGIN_INVALID");
        }
        verifyNoInteractions(files,calls);
    }
    @Test void resourceWaitHappensWithoutFileIoOrNativePreparation() {
        when(resources.tryAcquire(any(),eq(policy),eq(deadline))).thenThrow(new FileParseResourceWait(deadline.minusSeconds(1)));
        assertThatThrownBy(() -> invocation.prepare(run,node,tool,input,job,deadline)).isInstanceOf(FileParseResourceWait.class);
        verifyNoInteractions(files,calls);
    }
    @Test void declaredInputCannotBeSilentlyReboundToAnotherArtifact() {
        var forged=new FileParseToolInput(Map.of("source",Map.of("artifactId","32","checksumSha256",HASH)),Map.of(),List.of());
        assertThatThrownBy(() -> invocation.prepare(run,node,tool,forged,job,deadline)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(resources,files,calls);
    }
    @Test void aStricterFrozenNativeTimeoutReducesTheDeadlineBeforeAdmission() {
        var render=new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfRenderTool();
        var shortInput=new FileParseToolInput(input.values(),Map.of("timeoutSeconds",1),List.of());var start=deadline.minusSeconds(300);
        assertThat(invocation.deadline(run,node,render,shortInput,job,start,deadline)).isEqualTo(start.plusSeconds(1));
        assertThat(invocation.deadline(run,node,render,input,job,start,deadline)).isEqualTo(start.plusSeconds(60));
        verifyNoInteractions(resources,files,calls);
    }
}
