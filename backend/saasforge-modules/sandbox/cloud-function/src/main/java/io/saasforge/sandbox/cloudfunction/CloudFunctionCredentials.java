package io.saasforge.sandbox.cloudfunction;

import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.BearerGrant;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeExchange;

import java.util.Optional;
import java.util.function.BiFunction;

/** Credential authorization owned by the application composing the Sandbox and managed-function modules. */
public interface CloudFunctionCredentials {
    void requirePrepared(SandboxProviderPreparationContext context, CloudFunctionProviderBinding binding);

    ManagedFunctionSessionAuthority control(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding, long generation);

    ManagedFunctionSessionAuthority probe(Candidate candidate, ManagedFunctionRouteBinding route);

    boolean controlWasAdmitted(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding, String sessionId,
            long generation, ManagedFunctionSessionAuthority.Action action);

    Optional<SandboxProviderReceipt> runtimeFirstRecovery(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String sessionId, long generation, ManagedFunctionSessionAuthority.Action action);

    enum ReplacementRecovery { NOT_PROVEN, PREPARE_RECEIPT_REQUIRED, PREPARED_NOT_SENT, CREATE_ADMITTED }

    ReplacementRecovery replacementRecovery(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String replacementSessionId, long generation);

    record PausedReplacementRecovery(SandboxProviderReceipt activationReceipt, String physicalSessionDigest) { }

    Optional<PausedReplacementRecovery> pausedReplacementRecovery(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String replacementSessionId, long generation);

    enum RuntimeIntent { EXECUTE, READ_RECEIPT }

    SandboxFunctionRuntimeExchange useRuntime(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String sessionId, String physicalSessionBinding, SandboxFunctionRuntimeCall call,
            BiFunction<BearerGrant, RuntimeIntent, SandboxFunctionRuntimeExchange> action);
}
