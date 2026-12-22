package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;

import java.util.function.Consumer;

public interface SandboxProviderBindingProtector {

    SandboxProtectedProviderBinding protect(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String providerRouteDigest,
            SandboxPreparedProviderBinding preparedBinding);

    void use(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String expectedDigest,
            SandboxProtectedProviderBinding protectedBinding,
            Consumer<SandboxPreparedProviderBinding> action);
}
