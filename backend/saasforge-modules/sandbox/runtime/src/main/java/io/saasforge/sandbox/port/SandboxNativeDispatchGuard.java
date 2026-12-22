package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

/** Gate immediately before new provider IO. It never grants caller output acceptance or suppresses original late facts. */
@FunctionalInterface
public interface SandboxNativeDispatchGuard {
    void requireDispatch(SandboxRuntimeScope scope,Long operationId,SandboxProviderEffectPhase nextPhase);
    static void requireOwned(SandboxNativeDispatchGuard guard,SandboxRuntimeScope scope,
            io.saasforge.sandbox.core.runtime.SandboxOperation operation,SandboxProviderEffectPhase phase) {
        if(operation.origin()==null || !io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.owns(operation.origin().executionReference()))return;
        if(guard==null)throw new io.saasforge.sandbox.core.runtime.SandboxLeaseLostException("SANDBOX_NATIVE_DISPATCH_GUARD_UNAVAILABLE");
        guard.requireDispatch(scope,operation.id(),phase);
    }
}
