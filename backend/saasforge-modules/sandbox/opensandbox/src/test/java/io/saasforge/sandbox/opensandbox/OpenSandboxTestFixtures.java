package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec.OpenSandboxBinding;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

final class OpenSandboxTestFixtures {

    private OpenSandboxTestFixtures() {
    }

    static SandboxRuntimeScope scope() {
        return new SandboxRuntimeScope(10L, 20L);
    }

    static OpenSandboxBinding binding() {
        return binding("sha256:" + "a".repeat(64));
    }

    static OpenSandboxBinding binding(String bindingDigest) {
        return new OpenSandboxBinding(
                URI.create("https://server.local"),
                OpenSandboxControlAuthMode.API_KEY,
                "credential-ref",
                "local-docker",
                "sha256:" + "c".repeat(64),
                8080,
                "local",
                "v1",
                "runtime-secret-0123456789abcdef0123456789",
                "scope",
                bindingDigest,
                10L,
                20L,
                30L);
    }

    static SandboxProviderCredentialDeriver credentialDeriver() {
        return new SandboxProviderCredentialDeriver(
                Map.of("v1", "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8)),
                "v1");
    }

    static OpenSandboxSdkAdapter.RemoteSandbox remoteSandbox() {
        return new OpenSandboxSdkAdapter.RemoteSandbox(
                "os-1",
                "Running",
                Instant.parse("2026-09-12T00:00:00Z"),
                "sha256:" + "c".repeat(64),
                Map.of());
    }
}
