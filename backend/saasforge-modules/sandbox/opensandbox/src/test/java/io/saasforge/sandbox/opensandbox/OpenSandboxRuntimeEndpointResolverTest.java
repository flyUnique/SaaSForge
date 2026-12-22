package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenSandboxRuntimeEndpointResolverTest {

    @Test
    void signedEndpointHeadersAreBoundRedactedAndNeverAddedToBinding() {
        var resolver = new OpenSandboxRuntimeEndpointResolver();
        var endpoint = new OpenSandboxSdkAdapter.RemoteEndpoint(
                URI.create("https://sandbox.local/proxy?signature=secret-query"),
                Map.of("X-OpenSandbox-Token", "secret-header"));
        var material = resolver.resolve(
                OpenSandboxTestFixtures.binding(),
                endpoint,
                OpenSandboxTestFixtures.remoteSandbox(),
                OpenSandboxTestFixtures.scope(),
                "runtime-secret-0123456789abcdef",
                7L,
                Instant.parse("2026-09-12T00:00:00Z"));

        assertThat(material.toString()).doesNotContain("secret");
        assertThat(material.runtimeAccess().toString()).doesNotContain("secret-header").doesNotContain("secret-query");
        assertThat(material.runtimeAccess().bindingDigest()).startsWith("sha256:");
        assertThatThrownBy(() -> material.requireBinding(
                OpenSandboxTestFixtures.binding("sha256:" + "f".repeat(64)),
                OpenSandboxTestFixtures.scope(),
                30L))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void localDockerEndpointWithoutSchemeUsesControlPlaneScheme() {
        var resolver = new OpenSandboxRuntimeEndpointResolver();
        var endpoint = new OpenSandboxSdkAdapter.RemoteEndpoint(
                URI.create("host.docker.internal:45417"),
                Map.of());

        var material = resolver.resolve(
                OpenSandboxTestFixtures.binding(),
                endpoint,
                OpenSandboxTestFixtures.remoteSandbox(),
                OpenSandboxTestFixtures.scope(),
                "runtime-secret-0123456789abcdef",
                1L,
                Instant.parse("2026-09-12T00:00:00Z"));

        assertThat(material.runtimeEndpoint())
                .isEqualTo(URI.create("https://host.docker.internal:45417/operations"));
    }
}
