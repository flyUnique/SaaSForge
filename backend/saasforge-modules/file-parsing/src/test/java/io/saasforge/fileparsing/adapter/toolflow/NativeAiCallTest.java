package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeAiCall;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.security.PrincipalType;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NativeAiCallTest {
    @Test void lookupUsesTheExactOriginalAiFactWithoutModelOrMediaIo() {
        var fixture=new NativeOcrCallTest();var lease=fixture.lease();
        var target=new AiNativeModelCall.Target("registered-1",new AiModelProfile("multimodal-secondary","controlled","model",10000,1000),NativeOcrCallTest.HASH);
        var request=new AiModelRequest(target.profile().code(),target.profile().modelName(),List.of(AiMessage.userText("extract")),0,1000,Duration.ofSeconds(60),
                new tools.jackson.databind.json.JsonMapper().readTree("{}"),List.of(),AiToolChoiceMode.NONE,new AiModelInvocationContext(10L,7L,"actual"));
        var origin=new AiNativeModelCall.Origin(901L,1,lease.executionRef(),new AsyncJobRequester(PrincipalType.SYS_USER,8L));
        var call=new AiNativeModelCall(7L,10L,"actual:ai:call",NativeOcrCallTest.HASH,AiNativeModelCall.requestDigest(request),NativeOcrCallTest.DEADLINE,origin,target,List.of());
        var repo=mock(AiNativeModelRepository.class);var service=mock(NativeAiModelTurnService.class);
        var fact=new AiNativeModelRepository.Fact(500L,call,request,"producer",AiNativeModelRepository.State.UNKNOWN,null,null,null,null,"AI_RESPONSE_LOST");
        when(repo.prepare(call,request)).thenReturn(new AiNativeModelRepository.Preparation(fact,true));when(repo.find(7L,10L,500L)).thenReturn(Optional.of(fact));
        var operation=new NativeAiCall(lease,target,request,List.of(),origin.requestedBy(),repo,service,() -> {},identity -> {throw new AssertionError("no File IO");});
        var plan=new NativeCallPlan("AI_INVOCATION",target.profile().code(),target.profileVersion(),target.bindingDigest(),NativeOcrCallTest.HASH,"ai",1,NativeOcrCallTest.DEADLINE);
        var saved=operation.prepare(call.callIdentity(),plan);operation.verify(saved.reference(),call.callIdentity(),plan);
        assertThat(operation.lookup(saved.reference(),plan)).isInstanceOf(NativeCallOutcome.Unknown.class);
        assertThatThrownBy(() -> operation.verify(saved.reference(),"forged:identity",plan)).hasMessageContaining("FLOW_NATIVE_AI_BINDING_DRIFT");
        verifyNoInteractions(service);
    }
}
