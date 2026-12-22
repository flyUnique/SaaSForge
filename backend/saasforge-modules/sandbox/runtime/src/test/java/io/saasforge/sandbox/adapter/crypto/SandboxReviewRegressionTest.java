package io.saasforge.sandbox.adapter.crypto;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxReviewRegressionTest {
    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(11L, 21L);
    private static final String ROUTE = "sha256:" + "a".repeat(64);

    @Test
    void asyncCallerBindingDigestCannotSubstituteForRouteDigest() {
        byte[] bytes = "{\"endpoint\":\"https://sandbox.example\"}".getBytes(StandardCharsets.UTF_8);
        var prepared = new SandboxPreparedProviderBinding("test", "v1", "binding-v1", bytes,
                SandboxContentDigests.sha256(bytes), "scope-tag", Set.of());
        var codec = TestSandboxProtectorFactory.bindings();
        var stored = codec.protect(SCOPE, 31L, ROUTE, prepared);
        assertThatThrownBy(() -> codec.use(SCOPE, 31L, stored.digest(), stored, ignored -> { }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("provider route");
    }

    @Test
    void portTargetToStringOmitsStoredBody() {
        var codec = TestSandboxProtectorFactory.targets();
        var context = new SandboxPortTargetCodec.Context(SCOPE, 31L, 41L, "lease-id", "test", ROUTE,
                ROUTE, 1L, Instant.parse("2026-10-01T12:00:00Z"));
        var stored = codec.encode(context, new SandboxProviderPortTarget(
                new SandboxProviderInstanceReference("private-target-instance"), 8080, "http"));
        assertThat(stored.toString()).doesNotContain("private-target-instance", "instanceId");
    }

    @Test
    void sessionStorageRejectsChangedOrdinaryMetadataBeforeCallback() {
        byte[] bytes = "{\"endpoint\":\"https://sandbox.example\",\"token\":\"credential\"}"
                .getBytes(StandardCharsets.UTF_8);
        var codec = TestSandboxProtectorFactory.sessions();
        try (var original = new SandboxProviderSessionMaterial("session-v1", bytes,
                SandboxContentDigests.sha256(bytes), Set.of("token"))) {
            var stored = codec.protect(SCOPE, 31L, ROUTE, 7L, original);
            var changed = new SandboxProtectedProviderSession(
                    stored.payload().replace("sandbox.example", "changed.example"), stored.bindingDigest(),
                    stored.materialFormat(), stored.sessionDigest(), stored.fencingToken());
            assertThatThrownBy(() -> codec.use(SCOPE, 31L, ROUTE, 7L, changed, ignored -> { }))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test
    void bindingStorageRejectsChangedOrdinaryMetadataBeforeCallback() {
        byte[] bytes = "{\"endpoint\":\"https://sandbox.example\",\"token\":\"credential\"}"
                .getBytes(StandardCharsets.UTF_8);
        var codec = TestSandboxProtectorFactory.bindings();
        var original = new SandboxPreparedProviderBinding("test", "v1", "binding-v1", bytes,
                SandboxContentDigests.sha256(bytes), "scope-tag", Set.of("token"));
        var stored = codec.protect(SCOPE, 31L, ROUTE, original);
        var changed = new SandboxProtectedProviderBinding(
                stored.payload().replace("sandbox.example", "changed.example"), stored.providerRouteDigest(), stored.digest());
        assertThatThrownBy(() -> codec.use(SCOPE, 31L, ROUTE, changed, ignored -> { }))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
