package io.saasforge.ai.port;

import io.saasforge.ai.core.AiNativeModelCall;
import java.util.Optional;

/** Authoritative native phases on the existing AI invocation; no caller output acceptance occurs here. */
public interface AiNativeModelRepository {
    enum State { RESERVED,DISPATCHED,RETURNED,KNOWN_FAILED,UNKNOWN }
    record Fact(Long id,AiNativeModelCall call,AiModelRequest request,String producerToken,State state,AiModelResponse result,
            String resultDigest,String failureCode,Boolean failureRetryable,String unknownCode) {
        @Override public String toString() {return "AiNativeFact[id="+id+", state="+state+"]";}
    }
    record Preparation(Fact fact,boolean firstPreparation) { }
    Preparation prepare(AiNativeModelCall call,AiModelRequest request);
    Optional<Fact> find(Long tenantId,Long sourceAppId,Long id);
    boolean claim(Fact original);
    void returned(Fact original,AiModelResponse result);
    void knownFailure(Fact original,String safeCode,boolean retryable);
    void unknown(Fact original,String safeCode);
}
