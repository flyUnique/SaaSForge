package io.saasforge.sandbox.sessionruntime;

public interface SandboxFunctionRuntimeTransport {

    SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call);

    String endpointBindingDigest();

    default boolean canObservePending() { return false; }
}
