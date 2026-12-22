package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;

public interface SandboxFunctionRuntimeClient {

    SandboxProviderOperationResult execute(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request,
            SandboxFunctionRuntimeTransport transport
    );

    SandboxProviderHealth health(
            SandboxRuntimeScope scope,
            SandboxPreparedProviderBinding binding,
            SandboxFunctionRuntimeTransport transport
    );
}
