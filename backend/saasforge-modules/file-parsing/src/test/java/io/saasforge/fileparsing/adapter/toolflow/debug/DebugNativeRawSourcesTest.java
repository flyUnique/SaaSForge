package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DebugNativeRawSourcesTest {
    static final String HASH="a".repeat(64);
    static final FileParseFlowScope SCOPE=new FileParseFlowScope(7L,10L);
    static final tools.jackson.databind.json.JsonMapper JSON=io.saasforge.common.json.JsonContractSupport.strictMapper();
    @Test void ocrRawMustMatchTheActualScopedReturnedBody() {
        var repo=mock(OcrNativeRecognitionRepository.class);
        var raw=new OcrProviderResult("returned","text",List.of(),List.of(new OcrTextBlock("actual",0.9)),List.of(),List.of());
        var target=new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,new OcrExecutionProfile(10L,"profile","1","local",Map.of(),null),HASH);
        var call=new OcrNativeRecognitionCall(7L,10L,"ocr:call",HASH,Instant.parse("2026-10-31T00:00:00Z"),
                new OcrNativeRecognitionCall.Origin(901L,1,"async-job:901/attempt:1",new AsyncJobRequester(PrincipalType.SYS_USER,9L)),
                new OcrNativeRecognitionCall.Source("image",HASH,"image/png",1,1),target);
        var fact=new OcrNativeRecognitionRepository.Fact(123L,call,"token",OcrNativeRecognitionRepository.State.RETURNED,raw,
                CanonicalJson.sha256Hex(JSON.valueToTree(raw)),null,null,null,null);
        when(repo.find(7L,10L,123L)).thenReturn(Optional.of(fact));
        var verifier=new DebugNativeRawSources(Optional.of(repo),Optional.empty());
        var reference=new NativeReference("OCR_RECOGNITION",123L,NativeUse.DISPATCH,"ocr:1",target.bindingDigest());
        assertThatCode(() -> verifier.verify(SCOPE,reference,fact.resultDigest())).doesNotThrowAnyException();
        assertThatThrownBy(() -> verifier.verify(SCOPE,reference,HASH)).hasMessage("DEBUG_FLOW_RAW_BODY_DRIFT");
        assertThatThrownBy(() -> verifier.verify(new FileParseFlowScope(7L,20L),reference,fact.resultDigest())).isInstanceOf(IllegalStateException.class);
        when(repo.find(7L,10L,123L)).thenReturn(Optional.of(new OcrNativeRecognitionRepository.Fact(123L,call,"token",
                OcrNativeRecognitionRepository.State.UNKNOWN,null,null,null,null,null,"LOST")));
        assertThatThrownBy(() -> verifier.verify(SCOPE,reference,fact.resultDigest())).hasMessage("DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED");
    }
    @Test void aiRawUsesDecodedActualResponseAndAnUnconfiguredKindFailsClosed() {
        var repo=mock(AiNativeModelRepository.class);
        var target=new AiNativeModelCall.Target("1",new AiModelProfile("profile","controlled","model",1000,100),HASH);
        var call=new AiNativeModelCall(7L,10L,"ai:call",HASH,HASH,Instant.parse("2026-10-31T00:00:00Z"),
                new AiNativeModelCall.Origin(901L,1,"async-job:901/attempt:1",new AsyncJobRequester(PrincipalType.SYS_USER,9L)),target,List.of());
        var response=new AiModelResponse("actual-return",JSON.readTree("{\"value\":42}"),10,20);
        when(repo.find(7L,10L,456L)).thenReturn(Optional.of(new AiNativeModelRepository.Fact(456L,call,null,"token",
                AiNativeModelRepository.State.RETURNED,response,"provider-owned-fingerprint",null,null,null)));
        var reference=new NativeReference("AI_INVOCATION",456L,NativeUse.REUSE,"ai:1",target.bindingDigest());
        var verifier=new DebugNativeRawSources(Optional.empty(),Optional.of(repo));
        assertThatCode(() -> verifier.verify(SCOPE,reference,CanonicalJson.sha256Hex(JSON.valueToTree(response)))).doesNotThrowAnyException();
        assertThatThrownBy(() -> verifier.verify(SCOPE,reference,HASH)).hasMessage("DEBUG_FLOW_RAW_BODY_DRIFT");
        assertThatThrownBy(() -> new DebugNativeRawSources(Optional.empty(),Optional.empty()).verify(SCOPE,reference,HASH))
                .hasMessage("DEBUG_FLOW_RAW_NATIVE_SOURCE_UNAVAILABLE");
    }
}
