package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeOcrCall;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

class NativeOcrCallTest {
    static final String HASH="a".repeat(64);
    static final Instant DEADLINE=Instant.parse("2026-10-31T10:00:00Z");
    static final FlowNodeRef NODE=new FlowNodeRef(new FileParseFlowRunRef(new FileParseFlowScope(7L,10L),100L),200L);
    FileParseFlowNodeLease lease() {return new FileParseFlowNodeLease(NODE,300L,1,new FlowExecutionAuthority(1,1,900L,1,DEADLINE,901L,1,null,null,HASH,HASH,DEADLINE),"token","async-job:901/attempt:1");}
    OcrNativeRecognitionCall call() {return new OcrNativeRecognitionCall(7L,10L,"actual:native:identity",HASH,DEADLINE,
            new OcrNativeRecognitionCall.Origin(901L,1,lease().executionRef(),new AsyncJobRequester(PrincipalType.SYS_USER,8L)),
            new OcrNativeRecognitionCall.Source("source",HASH,"image/png",100,200),
            new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,new OcrExecutionProfile(10L,"text-primary","registered-1","local",Map.of(),null),HASH));}
    NativeCallPlan plan() {return new NativeCallPlan("OCR_RECOGNITION","text-primary","registered-1",call().target().bindingDigest(),HASH,"ocr",1,DEADLINE);}
    @Test void preparesTheRealOwnedReferenceAndLookupNeverCallsProviderOrFile() {
        var repo=mock(OcrNativeRecognitionRepository.class);var service=mock(NativeOcrRecognitionService.class);var fence=mock(Runnable.class);
        var fact=new OcrNativeRecognitionRepository.Fact(400L,call(),"producer",OcrNativeRecognitionRepository.State.UNKNOWN,null,null,null,null,null,"OCR_UNCONFIRMED");
        when(repo.prepare(call())).thenReturn(new OcrNativeRecognitionRepository.Preparation(fact,true));when(repo.find(7L,10L,400L)).thenReturn(Optional.of(fact));
        var operation=new NativeOcrCall(lease(),call().source(),call().target(),call().origin().requestedBy(),repo,service,fence,() -> {throw new AssertionError("no file IO");});
        var preparation=operation.prepare(call().callIdentity(),plan());
        assertThat(preparation.dispatchGranted()).isTrue();assertThat(preparation.reference().id()).isEqualTo(400L);
        operation.verify(preparation.reference(),call().callIdentity(),plan());
        assertThat(operation.lookup(preparation.reference(),plan())).isInstanceOf(NativeCallOutcome.Unknown.class);
        verifyNoInteractions(service);verify(fence).run();
        assertThatThrownBy(() -> operation.verify(preparation.reference(),"another:identity",plan())).hasMessageContaining("FLOW_NATIVE_OCR_BINDING_DRIFT");
    }
    @Test void nativeKnownFailureRetainsItsExactKindAndNeverBecomesContentFailure() {
        var fact=new OcrNativeRecognitionRepository.Fact(400L,call(),"producer",OcrNativeRecognitionRepository.State.KNOWN_FAILED,null,null,null,"OCR_PROVIDER_REJECTED",false,null);
        var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("OCR_RECOGNITION",400L,NativeUse.DISPATCH,plan().slot(),plan().targetBindingDigest());
        var outcome=(NativeCallOutcome.KnownFailure)NativeOcrCall.outcome(fact,ref);
        assertThat(outcome.failure().kind()).isEqualTo(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.HARD);
        assertThat(outcome.failure().contentReasons()).isEmpty();
    }
}
