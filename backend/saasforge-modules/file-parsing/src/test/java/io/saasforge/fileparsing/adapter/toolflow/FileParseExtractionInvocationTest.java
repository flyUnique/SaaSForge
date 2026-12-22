package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Real source declarations and preclaim admission, with native IO covered by owned-ledger tests. */
class FileParseExtractionInvocationTest {
    static final JsonMapper JSON=new JsonMapper();static final String HASH="a".repeat(64);
    final Instant deadline=Instant.parse("2026-10-31T10:00:00Z");
    final FileParseResourcePolicy cpu=new FileParseResourcePolicy(false,Set.of(),"cpu:preprocess",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
    final FileParseResourcePolicy ocr=new FileParseResourcePolicy(false,Set.of(),"ocr:controlled",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
    final FileParseResourceAdmission resources=mock(FileParseResourceAdmission.class);
    final FileParseArtifactPort files=mock(FileParseArtifactPort.class);
    final FileParseFlowNativeCallService calls=mock(FileParseFlowNativeCallService.class);
    final FileParseResourceCalls runner=mock(FileParseResourceCalls.class);
    final FileParseFlowRuntimeRecords.FlowRunSnapshot run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
    final FileParseFlowRuntimeRecords.NodeSnapshot node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
    final AsyncJob job=mock(AsyncJob.class);
    final FileParseArtifact source=new FileParseArtifact(31L,7L,10L,100L,null,400L,FileParseArtifactRole.PREPROCESS_PAGE,"actual-source","image/png",1,HASH,0,null,100,200,false,true,Map.of(),"SYSTEM",null,"actual-child",Instant.parse("2026-10-31T00:00:00Z"));
    final Map<String,Object> page=Map.of("itemKey","page-0","order",0,"pageIndex",0,"source",Map.of("artifactId","31","checksumSha256",HASH),"target",Map.of("groupId","150","profileVersionId","500","rootCode","root"),"nativeTextLength",0);
    final FileParseToolInput input=new FileParseToolInput(Map.of("page",page),Map.of("executionProfile",Map.of("code","text-primary","version","registered-1")),List.of());
    FileParseExtractionInvocation invocation;
    @BeforeEach void setup() {
        var scope=new FileParseFlowScope(7L,10L);when(run.id()).thenReturn(11L);when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(scope,100L,FileParseStageCode.EXTRACT));when(run.deadline()).thenReturn(deadline);
        when(node.id()).thenReturn(12L);when(node.scope()).thenReturn(scope);when(node.flowRunId()).thenReturn(11L);when(node.currentJobId()).thenReturn(901L);
        when(job.jobId()).thenReturn(901L);when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(10L);when(job.executionScope()).thenReturn(ExecutionScope.APP);when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(1);
        var target=new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,new OcrExecutionProfile(10L,"text-primary","registered-1","local",Map.of(),null),HASH);
        invocation=new FileParseExtractionInvocation((r,n,t,i) -> new FileParseExtractionInvocation.Binding(JSON.valueToTree(page),source,new FileParseExtractionInvocation.Ocr(target,ocr,null),new FileParseFlowPreprocessBudget(10000,100000),Duration.ofSeconds(60)),
                calls,mock(OcrNativeRecognitionRepository.class),mock(NativeOcrRecognitionService.class),mock(AiNativeModelRepository.class),mock(NativeAiModelTurnService.class),mock(FileParseFlowArtifactAuthorityPort.class),files,mock(FileParseExtractionArtifacts.class),resources,cpu,runner);
        when(resources.tryAcquire(any(),any(),eq(deadline))).thenAnswer(call -> new FileParseResourcePermit(21L,22L,call.getArgument(0),"permit-token",deadline,deadline));
    }
    @Test void nativeTextDoesNotRequireConfiguredOcrOrAiServices() {
        var text=new FileParseArtifact(32L,7L,10L,100L,null,400L,FileParseArtifactRole.NATIVE_TEXT,"actual-text","text/plain",1,HASH,0,null,null,null,false,true,Map.of(),"SYSTEM",null,"actual-child",Instant.parse("2026-10-31T00:00:00Z"));
        var nativePage=new java.util.LinkedHashMap<>(page);
        var textRef=Map.of("artifactId","32","checksumSha256",HASH);
        nativePage.put("source",textRef);nativePage.put("nativeText",textRef);
        var nativeInput=new FileParseToolInput(Map.of("page",nativePage),Map.of(),List.of());
        var nativeInvocation=new FileParseExtractionInvocation((r,n,t,i) -> new FileParseExtractionInvocation.Binding(JSON.valueToTree(nativePage),text,new FileParseExtractionInvocation.Native(text),new FileParseFlowPreprocessBudget(10000,100000),Duration.ofSeconds(60)),
                calls,mock(OcrNativeRecognitionRepository.class),java.util.Optional.empty(),mock(AiNativeModelRepository.class),java.util.Optional.empty(),mock(FileParseFlowArtifactAuthorityPort.class),files,mock(FileParseExtractionArtifacts.class),resources,cpu,runner);
        try(var prepared=nativeInvocation.prepare(run,node,new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),nativeInput,job,deadline)) {
            assertThat(prepared.input().artifacts()).containsExactly(text);
        }
        verify(resources).tryAcquire(any(),eq(cpu),eq(deadline));verifyNoInteractions(files,calls);
    }
    @Test void unavailableOcrFailsBeforeResourceAdmission() {
        var target=new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,new OcrExecutionProfile(10L,"text-primary","registered-1","local",Map.of(),null),HASH);
        var unavailable=new FileParseExtractionInvocation((r,n,t,i) -> new FileParseExtractionInvocation.Binding(JSON.valueToTree(page),source,new FileParseExtractionInvocation.Ocr(target,ocr,null),new FileParseFlowPreprocessBudget(10000,100000),Duration.ofSeconds(60)),
                calls,mock(OcrNativeRecognitionRepository.class),java.util.Optional.empty(),mock(AiNativeModelRepository.class),java.util.Optional.empty(),mock(FileParseFlowArtifactAuthorityPort.class),files,mock(FileParseExtractionArtifacts.class),resources,cpu,runner);
        assertThatThrownBy(() -> unavailable.prepare(run,node,new OcrExtractTool(),input,job,deadline)).hasMessageContaining("FLOW_OCR_EXECUTOR_UNAVAILABLE");
        verifyNoInteractions(resources,files,calls);
    }
    @Test void admitsCpuAndProviderBeforeClaimWithoutNativeOrFileIo() {
        try(var prepared=invocation.prepare(run,node,new OcrExtractTool(),input,job,deadline)) {assertThat(prepared.input().artifacts()).containsExactly(source);verifyNoInteractions(files,calls);}
        verify(resources).tryAcquire(any(),eq(cpu),eq(deadline));verify(resources).tryAcquire(any(),eq(ocr),eq(deadline));
    }
    @Test void vendorResourceWaitReleasesUnusedCpuAndDoesNotConsumeAnAttempt() {
        when(resources.tryAcquire(any(),eq(ocr),eq(deadline))).thenThrow(new FileParseResourceWait(deadline.minusSeconds(1)));
        assertThatThrownBy(() -> invocation.prepare(run,node,new OcrExtractTool(),input,job,deadline)).isInstanceOf(FileParseResourceWait.class);
        verify(resources).release(any(),eq(true));verifyNoInteractions(files,calls);
    }
    @Test void theDeclaredPageCannotBeReplacedByAnotherOwnedArtifact() {
        var changed=new java.util.LinkedHashMap<>(page);changed.put("source",Map.of("artifactId","32","checksumSha256",HASH));
        var forged=new FileParseToolInput(Map.of("page",changed),input.parameters(),List.of());
        assertThatThrownBy(() -> invocation.prepare(run,node,new OcrExtractTool(),forged,job,deadline)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(resources,files,calls);
    }
    @Test void profileTimeoutReducesTheOriginalDeadlineBeforeAdmission() {
        var start=deadline.minusSeconds(300);
        assertThat(invocation.deadline(run,node,new OcrExtractTool(),input,job,start,deadline)).isEqualTo(start.plusSeconds(60));
        assertThat(new OcrExtractTool().descriptor().portGrants()).contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.PREPROCESS);
    }
    @Test void aPageDescriptorCannotClaimADifferentPhysicalPageIndex() {
        var changed=new java.util.LinkedHashMap<>(page);changed.put("pageIndex",1);
        var target=new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,new OcrExecutionProfile(10L,"text-primary","registered-1","local",Map.of(),null),HASH);
        assertThatThrownBy(() -> new FileParseExtractionInvocation.Binding(JSON.valueToTree(changed),source,new FileParseExtractionInvocation.Ocr(target,ocr,null),new FileParseFlowPreprocessBudget(10000,100000),Duration.ofSeconds(60)))
                .hasMessageContaining("FLOW_EXTRACTION_PAGE_SOURCE_DRIFT");
    }
    @Test void multimodalExtractionMustActuallyBindItsDeclaredPageAsMedia() {
        var target=new io.saasforge.ai.core.AiNativeModelCall.Target("registered-1",new io.saasforge.ai.core.AiModelProfile("multimodal-secondary","controlled","model",10000,1000),HASH);
        var request=new io.saasforge.ai.port.AiModelRequest(target.profile().code(),target.profile().modelName(),List.of(io.saasforge.ai.port.AiMessage.userText("extract")),0,1000,Duration.ofSeconds(60),JSON.readTree("{}"),List.of(),io.saasforge.ai.port.AiToolChoiceMode.NONE,new io.saasforge.ai.port.AiModelInvocationContext(10L,7L,"actual"));
        assertThatThrownBy(() -> new FileParseExtractionInvocation.Binding(JSON.valueToTree(page),source,new FileParseExtractionInvocation.Multimodal(target,request,List.of(),ocr),new FileParseFlowPreprocessBudget(10000,100000),Duration.ofSeconds(60)))
                .hasMessageContaining("FLOW_EXTRACTION_MEDIA_DRIFT");
    }

    @Test void theOriginalDeadlineBoundsTheWholeToolAndAnAbandonedBodyRetainsBothPermits() {
        when(runner.executeAdmitted(eq(deadline),any())).thenThrow(new io.saasforge.fileparsing.core.stage.FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_TIMEOUT",true));
        var nodeRef=new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(new FileParseFlowScope(7L,10L),11L),12L);
        var lease=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease(nodeRef,300L,1,new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(1,1,900L,1,deadline,901L,1,null,null,HASH,HASH,deadline),"token","actual-child");
        try(var prepared=invocation.prepare(run,node,new OcrExtractTool(),input,job,deadline)) {
            assertThat(prepared.execute(lease).failure().kind()).isEqualTo(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.TEMPORARY);
            assertThat(prepared.completedForAdmission()).isFalse();
        }
        verify(resources,org.mockito.Mockito.times(2)).release(any(),eq(false));verifyNoInteractions(files,calls);
    }

}
