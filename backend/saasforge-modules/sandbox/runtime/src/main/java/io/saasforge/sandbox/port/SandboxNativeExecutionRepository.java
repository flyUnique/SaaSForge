package io.saasforge.sandbox.port;

import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import java.util.Optional;

/** Sandbox owns the composite invocation; its actual provider operations remain separately authoritative. */
public interface SandboxNativeExecutionRepository {
    enum State { RESERVED, DISPATCHED, RETURNED, KNOWN_FAILED, UNKNOWN }
    record Fact(Long id,SandboxNativeExecutionCall call,String producerToken,State state,String commandDigest,
            SandboxNativeExecutionResult result,String resultDigest,String failureCode,String unknownCode) { }
    record Preparation(Fact fact,boolean firstPreparation) { }
    Preparation prepare(SandboxNativeExecutionCall call);
    Optional<Fact> find(SandboxRuntimeScope scope,Long id);
    /** Read-only original stat/read reconstruction. No dispatch, caller renewal or source-state mutation. */
    Optional<SandboxNativeExecutionResult> findKnownResult(Fact original);
    boolean claim(Fact original,String commandDigest);
    void unknown(Fact original,String safeCode);
    void knownFailure(Fact original,String safeCode);
    void returned(Fact original,SandboxNativeExecutionResult result);
}
