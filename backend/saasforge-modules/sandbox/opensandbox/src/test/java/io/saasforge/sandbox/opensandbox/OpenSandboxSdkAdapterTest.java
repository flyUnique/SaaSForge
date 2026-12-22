package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.domain.exceptions.InvalidArgumentException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec.OpenSandboxBinding;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenSandboxSdkAdapterTest {

    @Test
    void noAuthModeSkipsSecretResolutionAndOpensGatewayWithoutApiKey() {
        AtomicInteger secretCalls = new AtomicInteger();
        AtomicReference<Optional<String>> receivedApiKey = new AtomicReference<>();
        var secrets = new io.saasforge.sandbox.port.SandboxProviderCredentialPort() {
        @Override
        public void validateReference(
            io.saasforge.metadata.MetadataScope routeScope,
            Long sourceAppId,
            String providerCode,
            io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
            String purpose
    ) {
            throw new AssertionError("Unused test capability: SandboxProviderCredentialPort.validateReference");
        }



            @Override
            public <T> T use(
                    SandboxRuntimeScope scope,
                    String providerCode,
                    io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
                    String purpose,
                    java.util.function.Function<byte[], T> action
            ) {
                secretCalls.incrementAndGet();
                throw new AssertionError("no-auth must not resolve a secret");
            }
        };
        var adapter = new OpenSandboxSdkAdapter(Optional.of(secrets), (binding, apiKey) -> {
            receivedApiKey.set(apiKey);
            return new RecordingGateway();
        }, name -> null);

        assertThat(adapter.list(scope(), noAuthBinding(), Map.of())).isEmpty();
        assertThat(secretCalls).hasValue(0);
        assertThat(receivedApiKey.get()).isEmpty();
    }

    @Test
    void allLifecycleCallsUseOneScopedControlCredentialPurpose() {
        var purposes = new java.util.ArrayList<String>();
        var secrets = new io.saasforge.sandbox.port.SandboxProviderCredentialPort() {
        @Override
        public void validateReference(
            io.saasforge.metadata.MetadataScope routeScope,
            Long sourceAppId,
            String providerCode,
            io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
            String purpose
    ) {
            throw new AssertionError("Unused test capability: SandboxProviderCredentialPort.validateReference");
        }



            @Override
            public <T> T use(SandboxRuntimeScope scope, String providerCode,
                    io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
                    String purpose, java.util.function.Function<byte[], T> action) {
                purposes.add(purpose);
                // Stop before opening the SDK transport; no credentials or network are needed.
                throw new IllegalStateException("test credential boundary");
            }
        };
        var adapter = new OpenSandboxSdkAdapter(Optional.of(secrets));
        for (Runnable call : List.<Runnable>of(
                () -> adapter.create(scope(), binding(), spec()),
                () -> adapter.inspect(scope(), binding(), "os-1"),
                () -> adapter.list(scope(), binding(), Map.of()),
                () -> adapter.renew(scope(), binding(), "os-1", Duration.ofMinutes(5)),
                () -> adapter.pause(scope(), binding(), "os-1"),
                () -> adapter.resume(scope(), binding(), "os-1"),
                () -> adapter.kill(scope(), binding(), "os-1"))) {
            assertThatThrownBy(call::run).isInstanceOf(RuntimeException.class);
        }
        assertThat(purposes).hasSize(7).containsOnly("opensandbox-control");
    }

    @Test
    void endpointWithoutSchemeUsesTheConfiguredControlPlaneScheme() {
        assertThat(OpenSandboxSdkAdapter.endpointUri("127.0.0.1:52217", "http"))
                .isEqualTo(URI.create("http://127.0.0.1:52217"));
    }

    @Test
    void createTimeoutAfterDispatchIsUnknownAndReconcilesByExactMetadata() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.createFailure = new RuntimeException("timeout");
        var adapter = new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway);
        var spec = spec();

        assertThatThrownBy(() -> adapter.create(scope(), binding(), spec))
                .isInstanceOf(OpenSandboxSdkAdapter.OpenSandboxAcceptanceUnknownException.class);
        assertThat(gateway.createCalls).isEqualTo(1);

        gateway.createFailure = null;
        gateway.sandboxes = List.of(remote("os-1", spec.metadata()));
        assertThat(adapter.reconcileCreate(scope(), binding(), spec.metadata()))
                .get().extracting(OpenSandboxSdkAdapter.RemoteSandbox::id).isEqualTo("os-1");
        assertThat(gateway.createCalls).isEqualTo(1);
    }

    @Test
    void reconciliationRejectsAmbiguousOrCrossBindingMatches() {
        RecordingGateway gateway = new RecordingGateway();
        var adapter = new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway);
        Map<String, String> expected = spec().metadata();
        gateway.sandboxes = List.of(
                remote("os-1", expected),
                remote("os-2", expected));
        assertThatThrownBy(() -> adapter.reconcileCreate(scope(), binding(), expected))
                .isInstanceOf(RuntimeException.class);

        gateway.sandboxes = List.of(remote("os-3", Map.of("saasforge.scope", "different")));
        assertThat(adapter.reconcileCreate(scope(), binding(), expected)).isEmpty();
    }

    @Test
    void reconciliationAcceptsServerDisplayTagsOnlyWithExactRecoveryMetadata() {
        RecordingGateway gateway = new RecordingGateway();
        var adapter = new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway);
        var expected = spec().metadata();
        gateway.sandboxes = List.of(new OpenSandboxSdkAdapter.RemoteSandbox(
                "os-tagged", "Running", Instant.MAX, "saasforge/sandbox-runtime:local", expected));
        assertThat(adapter.reconcileCreate(scope(), binding(), expected)).get()
                .extracting(OpenSandboxSdkAdapter.RemoteSandbox::id).isEqualTo("os-tagged");
        var changed = new java.util.HashMap<>(expected);
        changed.put("saasforge.runtime", "different-image-digest");
        gateway.sandboxes = List.of(new OpenSandboxSdkAdapter.RemoteSandbox(
                "os-other", "Running", Instant.MAX, "saasforge/sandbox-runtime:local", changed));
        assertThat(adapter.reconcileCreate(scope(), binding(), expected)).isEmpty();
    }

    @Test
    void reconciliationStillRejectsExplicitConflictingImageDigests() {
        RecordingGateway gateway = new RecordingGateway();
        var adapter = new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway);
        for (String image : List.of("sha256:" + "d".repeat(64), "runtime@sha256:" + "d".repeat(64))) {
            gateway.sandboxes = List.of(new OpenSandboxSdkAdapter.RemoteSandbox(
                    "os-conflict", "Running", Instant.MAX, image, spec().metadata()));
            assertThat(adapter.reconcileCreate(scope(), binding(), spec().metadata())).isEmpty();
        }
        gateway.sandboxes = List.of(new OpenSandboxSdkAdapter.RemoteSandbox(
                "os-digest", "Running", Instant.MAX, "runtime@" + binding().runtimeImageDigest(), spec().metadata()));
        assertThat(adapter.reconcileCreate(scope(), binding(), spec().metadata())).isPresent();
    }

    @Test
    void createKeepsExplicitSdkRejectionsOutOfUnknownAcceptance() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.createFailure = new InvalidArgumentException();
        var adapter = new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway);

        assertThatThrownBy(() -> adapter.create(scope(), binding(), spec()))
                .isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void physicalTtlRotatesAtVendorMaximumWithoutRestrictingLogicalTtl() {
        assertThat(OpenSandboxSdkAdapter.physicalTtl(Duration.ofDays(30))).isEqualTo(Duration.ofHours(24));
        assertThat(OpenSandboxSdkAdapter.physicalTtl(Duration.ofMinutes(10))).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void officialConnectionSeparatesProtocolFromServerAuthority() {
        var config = OpenSandboxSdkAdapter.connectionConfig(binding(), Optional.of("local-api-key"), name -> null);

        assertThat(config.getProtocol()).isEqualTo("http");
        assertThat(config.getDomain()).isEqualTo("127.0.0.1:8080");
        assertThat(config.getApiKey()).isEqualTo("local-api-key");
    }

    @Test
    void officialConnectionAllowsNoApiKeyForLocalServer() {
        var config = OpenSandboxSdkAdapter.connectionConfig(noAuthBinding(), Optional.empty(), name -> null);

        assertThat(config.getProtocol()).isEqualTo("http");
        assertThat(config.getDomain()).isEqualTo("127.0.0.1:8080");
        assertThat(config.getApiKey()).isEmpty();
    }

    @Test
    void noAuthRejectsSdkEnvironmentFallbackKey() {
        assertThatThrownBy(() -> OpenSandboxSdkAdapter.connectionConfig(
                noAuthBinding(), Optional.empty(), name -> "unexpected-key"
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OPEN_SANDBOX_API_KEY");
    }

    @Test
    void signedEndpointExpiryUsesUnixEpochSecondsInsteadOfRelativeTtlSeconds() {
        Instant now = Instant.parse("2026-09-12T00:00:00Z");

        assertThat(OpenSandboxSdkAdapter.signedEndpointExpiresAt(Duration.ofMinutes(5), now))
                .isEqualTo(now.plus(Duration.ofMinutes(5)).getEpochSecond());
    }

    private static OpenSandboxSdkAdapter.CreateSpec spec() {
        return new OpenSandboxSdkAdapter.CreateSpec(
                Map.of(
                        "saasforge.scope", "scope",
                        "saasforge.attempt", "attempt",
                        "saasforge.binding", "sha256:" + "a".repeat(64),
                        "saasforge.runtime", "sha256:" + "c".repeat(64),
                        "saasforge.namespace", "local"),
                Duration.ofDays(7),
                "runtime-secret-0123456789abcdef");
    }

    private static SandboxRuntimeScope scope() {
        return new SandboxRuntimeScope(10L, 20L);
    }

    private static OpenSandboxBinding binding() {
        return new OpenSandboxBinding(
                URI.create("http://127.0.0.1:8080"),
                OpenSandboxControlAuthMode.API_KEY,
                "credential-ref",
                "local-docker",
                "sha256:" + "c".repeat(64),
                8080,
                "local",
                "v1",
                "runtime-secret-0123456789abcdef0123456789",
                "scope",
                "sha256:" + "a".repeat(64),
                10L,
                20L,
                30L);
    }

    private static OpenSandboxBinding noAuthBinding() {
        return new OpenSandboxBinding(
                URI.create("http://127.0.0.1:8080"),
                OpenSandboxControlAuthMode.NONE,
                null,
                "local-docker",
                "sha256:" + "c".repeat(64),
                8080,
                "local",
                "v1",
                "runtime-secret-0123456789abcdef0123456789",
                "scope",
                "sha256:" + "a".repeat(64),
                10L,
                20L,
                30L);
    }

    private static OpenSandboxSdkAdapter.RemoteSandbox remote(String id, Map<String, String> metadata) {
        return new OpenSandboxSdkAdapter.RemoteSandbox(
                id,
                "Running",
                Instant.parse("2026-09-12T00:00:00Z"),
                "sha256:" + "c".repeat(64),
                metadata);
    }

    private static final class RecordingGateway implements OpenSandboxSdkAdapter.Gateway {
        private RuntimeException createFailure;
        private int createCalls;
        private List<OpenSandboxSdkAdapter.RemoteSandbox> sandboxes = List.of();

        @Override
        public OpenSandboxSdkAdapter.RemoteSandbox create(
                OpenSandboxBinding binding,
                OpenSandboxSdkAdapter.CreateSpec spec
        ) {
            createCalls++;
            if (createFailure != null) {
                throw createFailure;
            }
            return remote("created", spec.metadata());
        }

        @Override
        public List<OpenSandboxSdkAdapter.RemoteSandbox> list(Map<String, String> metadata) {
            return sandboxes;
        }
    }
}
