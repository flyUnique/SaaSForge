package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.domain.ManagedFunctionNativeCall;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Managed Function owns dispatch uncertainty and immutable original returns, independently of its caller's lifetime. */
public interface ManagedFunctionNativeInvocationRepository {
    enum State { RESERVED, DISPATCHED, RETURNED, KNOWN_FAILED, UNKNOWN }
    record Fact(Long id, ManagedFunctionNativeCall call, String producerToken, State state,
            JsonNode output, String outputDigest, String runtimeRequestId, String failureCode, Boolean failureRetryable, String unknownCode) {
        public Fact { if(output!=null) output=output.deepCopy(); }
        @Override public JsonNode output() { return output==null?null:output.deepCopy(); }
    }
    record Preparation(Fact fact, boolean firstPreparation) { }
    Preparation prepare(ManagedFunctionNativeCall call);
    Optional<Fact> find(Long tenantId, Long sourceAppId, Long id);
    boolean claim(Fact original);
    void returned(Fact original, JsonNode output, String runtimeRequestId);
    void knownFailure(Fact original, String safeCode, boolean retryable);
    void unknown(Fact original, String safeCode);
}
