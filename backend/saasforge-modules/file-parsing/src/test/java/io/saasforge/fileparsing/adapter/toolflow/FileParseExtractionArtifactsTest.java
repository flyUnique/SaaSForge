package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseExtractionArtifactsTest {
    @Test void remotePreparedBytesKeepTheirMimeAndCannotPublishAnUnknownNativeFile() {
        var calls=mock(FileParseFlowNativeCallService.class);var publication=mock(ProductionFlowArtifactAdapter.class);var files=mock(FileParseArtifactPort.class);
        var helper=new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts(calls,mock(FileParseFlowPreprocessRepository.class),mock(FileParseFlowArtifactAuthorityPort.class),files,publication,mock(FileParseResourceCalls.class));
        var ref=new NativeReference("PREPROCESS_UNIT",500L,NativeUse.DISPATCH,"remote:1",NativeOcrCallTest.HASH);
        when(calls.execute(any(),any(NativeCallPlan.class),any(),any())).thenReturn(new NativeCallOutcome.Unknown(ref,"STORAGE_RETURN_UNKNOWN"));
        var source=new FileParseArtifact(31L,7L,10L,100L,null,400L,FileParseArtifactRole.PREPROCESS_PAGE,"controlled","image/png",1,NativeOcrCallTest.HASH,0,null,100,200,false,true,Map.of(),"SYSTEM",null,"actual-child",Instant.parse("2026-10-31T00:00:00Z"));
        assertThatThrownBy(() -> helper.store(new NativeOcrCallTest().lease(),new FileParseExecutionScope(7L,10L,100L),source,FileParseArtifactRole.EVIDENCE,"remote-output","application/pdf",new byte[]{37,80,68,70},null,Map.of("nativeCompletionDigest",NativeOcrCallTest.HASH),new FileParseFlowPreprocessBudget(10000,100000),0))
            .isInstanceOfSatisfying(FileParseExtractionNativeFailure.class,failure -> assertThat(failure.failure().kind()).isEqualTo(FileParseToolResult.FailureKind.UNKNOWN));
        assertThatThrownBy(() -> helper.store(new NativeOcrCallTest().lease(),new FileParseExecutionScope(7L,10L,100L),source,FileParseArtifactRole.EXTRACTED_JSON,"remote-output","application/pdf",new byte[]{1},null,Map.of(),new FileParseFlowPreprocessBudget(10000,100000),0))
            .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(publication,files);
    }

    @Test void anUnconfirmedOrHardFileReturnCannotPublishOrBecomeContentFailure() {
        for(boolean unknown:List.of(true,false)) {
            var calls=mock(FileParseFlowNativeCallService.class);var publication=mock(ProductionFlowArtifactAdapter.class);var files=mock(FileParseArtifactPort.class);
            var helper=new FileParseExtractionArtifacts(calls,mock(FileParseFlowPreprocessRepository.class),mock(FileParseFlowArtifactAuthorityPort.class),files,publication,mock(FileParseResourceCalls.class));
            var ref=new NativeReference("PREPROCESS_UNIT",500L,NativeUse.DISPATCH,"raw:1",NativeOcrCallTest.HASH);
            NativeCallOutcome outcome=unknown?new NativeCallOutcome.Unknown(ref,"STORAGE_RETURN_UNKNOWN"):
                    new NativeCallOutcome.KnownFailure(ref,new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,"STORAGE_REJECTED",Set.of(),List.of()));
            when(calls.execute(any(),any(NativeCallPlan.class),any(),any())).thenReturn(outcome);
            var source=new FileParseArtifact(31L,7L,10L,100L,null,400L,FileParseArtifactRole.PREPROCESS_PAGE,"controlled","image/png",1,NativeOcrCallTest.HASH,0,null,100,200,false,true,Map.of(),"SYSTEM",null,"actual-child",Instant.parse("2026-10-31T00:00:00Z"));
            assertThatThrownBy(() -> helper.store(new NativeOcrCallTest().lease(),new FileParseExecutionScope(7L,10L,100L),source,FileParseArtifactRole.OCR_RAW,"raw",
                    new tools.jackson.databind.json.JsonMapper().readTree("{}"),Map.of("recognitionId","400"),new FileParseFlowPreprocessBudget(10000,100000),0))
                    .isInstanceOfSatisfying(FileParseExtractionNativeFailure.class,failure -> {
                        assertThat(failure.failure().kind()).isEqualTo(unknown?FileParseToolResult.FailureKind.UNKNOWN:FileParseToolResult.FailureKind.HARD);
                        assertThat(failure.failure().contentReasons()).isEmpty();
                    });
            verifyNoInteractions(publication,files);
        }
    }
}
