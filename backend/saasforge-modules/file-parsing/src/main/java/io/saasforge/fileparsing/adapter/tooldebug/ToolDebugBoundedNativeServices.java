package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugJson;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Optional;

/** The original single-dispatch algorithms, with a standalone raw budget before canonical retention allocation. */
final class ToolDebugBoundedNativeServices {
    private ToolDebugBoundedNativeServices() { }
    static NativeAiModelTurnService ai(BuiltinToolDebugOperations.Dependencies ports) {
        if(ports.policy().aiModels()==null)return ports.ai();
        return new NativeAiModelTurnService(new AiFacts(ports.aiFacts(),ports),ports.policy().aiModels());
    }
    static NativeOcrRecognitionService ocr(BuiltinToolDebugOperations.Dependencies ports) {
        if(ports.policy().ocrSynchronous()==null)return ports.ocr();
        return new NativeOcrRecognitionService(new OcrFacts(ports.ocrFacts(),ports),ports.policy().ocrSynchronous());
    }
    private record AiFacts(AiNativeModelRepository delegate,BuiltinToolDebugOperations.Dependencies ports) implements AiNativeModelRepository {
        @Override public Preparation prepare(AiNativeModelCall call,AiModelRequest request){return delegate.prepare(call,request);}
        @Override public Optional<Fact> find(Long tenant,Long app,Long id){return delegate.find(tenant,app,id);}
        @Override public boolean claim(Fact fact){return delegate.claim(fact);}
        @Override public void returned(Fact fact,AiModelResponse result) {
            try {ToolDebugJson.canonicalBytes(ports.json().valueToTree(result),20971520);}
            catch(IllegalArgumentException rejected){delegate.knownFailure(fact,"AI_NATIVE_RESULT_BUDGET_REJECTED",false);return;}
            delegate.returned(fact,result);
        }
        @Override public void knownFailure(Fact fact,String code,boolean retryable){delegate.knownFailure(fact,code,retryable);}
        @Override public void unknown(Fact fact,String code){delegate.unknown(fact,code);}
    }
    private record OcrFacts(OcrNativeRecognitionRepository delegate,BuiltinToolDebugOperations.Dependencies ports) implements OcrNativeRecognitionRepository {
        @Override public Preparation prepare(OcrNativeRecognitionCall call){return delegate.prepare(call);}
        @Override public Optional<Fact> find(Long tenant,Long app,Long id){return delegate.find(tenant,app,id);}
        @Override public boolean claim(Fact fact){return delegate.claim(fact);}
        @Override public void returned(Fact fact,OcrProviderResult result) {
            try {ToolDebugJson.canonicalBytes(ports.json().valueToTree(result),20971520);}
            catch(IllegalArgumentException rejected){delegate.knownFailure(fact,"OCR_NATIVE_RESULT_BUDGET_REJECTED",false);return;}
            delegate.returned(fact,result);
        }
        @Override public void knownFailure(Fact fact,String code,boolean retryable){delegate.knownFailure(fact,code,retryable);}
        @Override public void unknown(Fact fact,String code){delegate.unknown(fact,code);}
    }
}
