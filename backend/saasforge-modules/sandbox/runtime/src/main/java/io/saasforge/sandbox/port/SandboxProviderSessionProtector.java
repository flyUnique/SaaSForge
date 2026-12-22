package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;

import java.util.function.Consumer;

public interface SandboxProviderSessionProtector {

    SandboxProtectedProviderSession protect(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String preparedBindingDigest,
            long fencingToken,
            SandboxProviderSessionMaterial material);

    void use(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String expectedBindingDigest,
            long expectedFence,
            SandboxProtectedProviderSession protectedSession,
            Consumer<SandboxProviderSessionMaterial> action);
}
