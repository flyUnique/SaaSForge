package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxProviderCredentialDeriverTest {

    @Test
    void derivesVersionedProviderCredentialFromExistingSandboxKeyring() {
        byte[] key = "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8);
        var deriver = new SandboxProviderCredentialDeriver(Map.of("v1", key), "v1");

        var credential = deriver.deriveActive(
                "opensandbox-runtime-v1",
                new SandboxRuntimeScope(100L, 200L),
                300L,
                400L,
                "sha256:" + "a".repeat(64));

        assertThat(credential.keyVersion()).isEqualTo("v1");
        assertThat(credential.value()).isEqualTo("Z3V9pBz2MtqCXJ9zPJkvv8kRUfK01wwlz94_rVO8lcI");
        assertThat(deriver.derive(
                "v1",
                "opensandbox-runtime-v1",
                new SandboxRuntimeScope(100L, 200L),
                300L,
                400L,
                "sha256:" + "a".repeat(64)))
                .isEqualTo(credential.value());
    }

    @Test
    void credentialChangesWhenTrustedOperationIdentityChanges() {
        byte[] key = "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8);
        var deriver = new SandboxProviderCredentialDeriver(Map.of("v1", key), "v1");

        String first = deriver.derive(
                "v1",
                "opensandbox-runtime-v1",
                new SandboxRuntimeScope(100L, 200L),
                300L,
                400L,
                "sha256:" + "a".repeat(64));
        String otherOperation = deriver.derive(
                "v1",
                "opensandbox-runtime-v1",
                new SandboxRuntimeScope(100L, 200L),
                300L,
                401L,
                "sha256:" + "a".repeat(64));

        assertThat(otherOperation).isNotEqualTo(first);
    }
}
