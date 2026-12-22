package io.saasforge.sandbox.adapter.crypto;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxStorageBoundaryTest {
    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(11L, 21L);
    private static final String ROUTE = "sha256:" + "a".repeat(64);

    @Test
    void ordinaryBindingMetadataIsReadableInStoredJson() {
        byte[] bytes = "{\"endpoint\":\"https://sandbox.example\",\"template\":\"generic\"}"
                .getBytes(StandardCharsets.UTF_8);
        var binding = new SandboxPreparedProviderBinding("test", "v1", "binding-v1", bytes,
                SandboxContentDigests.sha256(bytes), "scope-tag", java.util.Set.of());
        var stored = TestSandboxProtectorFactory.bindings().protect(SCOPE, 31L, ROUTE, binding);
        assertThat(stored.payload()).contains("sandbox.example", "generic");
    }

    @Test
    void ordinarySessionMetadataIsReadableInStoredJson() {
        byte[] bytes = "{\"instanceId\":\"instance-123\",\"generation\":7}"
                .getBytes(StandardCharsets.UTF_8);
        try (var material = new SandboxProviderSessionMaterial("session-v1", bytes,
                SandboxContentDigests.sha256(bytes), java.util.Set.of())) {
            var stored = TestSandboxProtectorFactory.sessions().protect(SCOPE, 31L, ROUTE, 7, material);
            assertThat(stored.payload()).contains("instance-123", "generation");
        }
    }
    @Test
    void onlyDeclaredCredentialsAreEncryptedAndAuthenticatedAcrossApps() {
        byte[] bytes = "{\"endpoint\":\"https://sandbox.example\",\"token\":\"secret-runtime-token\"}"
                .getBytes(StandardCharsets.UTF_8);
        var codec = TestSandboxProtectorFactory.sessions();
        try (var material = new SandboxProviderSessionMaterial("session-v1", bytes,
                SandboxContentDigests.sha256(bytes), Set.of("token"))) {
            var stored = codec.protect(SCOPE, 31L, ROUTE, 7, material);
            assertThat(stored.payload()).contains("sandbox.example", "credentials", "token")
                    .doesNotContain("secret-runtime-token");
            codec.use(SCOPE, 31L, ROUTE, 7, stored, restored -> {
                byte[] recovered = restored.use(content -> content.clone());
                assertThat(recovered).isEqualTo(bytes);
                assertThat(restored.credentialFields()).containsExactly("token");
            });
            assertThatThrownBy(() -> codec.use(new SandboxRuntimeScope(11L, 22L), 31L,
                    ROUTE, 7, stored, ignored -> { })).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void opaqueNonUtf8ProviderMaterialKeepsExactBytesWithoutEncryption() {
        byte[] bytes = new byte[]{0, (byte) 0xff, (byte) 0xc3, 1};
        var codec = TestSandboxProtectorFactory.sessions();
        try (var material = new SandboxProviderSessionMaterial("opaque-provider-format", bytes,
                SandboxContentDigests.sha256(bytes), Set.of())) {
            var stored = codec.protect(SCOPE, 31L, ROUTE, 7, material);
            assertThat(stored.payload()).contains("BASE64", "\"credentials\":{}");
            codec.use(SCOPE, 31L, ROUTE, 7, stored, restored -> {
                byte[] recovered = restored.use(content -> content.clone());
                assertThat(recovered).isEqualTo(bytes);
            });
        }
    }

}
