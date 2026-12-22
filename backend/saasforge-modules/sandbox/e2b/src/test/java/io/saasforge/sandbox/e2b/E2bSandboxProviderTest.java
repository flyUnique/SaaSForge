package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class E2bSandboxProviderTest {

    private static final String TEMPLATE_DIGEST = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PROFILE_DIGEST = "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String BINDING_DIGEST = "sha256:cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
    private static final Instant NOW = Instant.parse("2026-08-26T00:00:00Z");

    private final E2bSandboxClient client = mock(E2bSandboxClient.class);
    private final E2bSandboxProperties properties = properties();
    private final E2bSandboxProvider provider = new E2bSandboxProvider(
            client,
            properties,
            new E2bProviderBindingCodec(new tools.jackson.databind.json.JsonMapper(), properties),
            mock(SandboxProviderCredentialPort.class)
    );

    @Test
    void declaresOnlySupportedRuntimeCapabilities() {
        assertThat(provider.providerCode()).isEqualTo("e2b");
        assertThat(provider.protocolVersion()).isEqualTo(E2bProtocolManifest.current().protocolVersion());
        assertThat(provider.conformanceDeclaration().completeBaselineDeclared()).isTrue();
        provider.conformanceDeclaration().validateRuntimeBaseline();
    }

    @Test
    void delegatesPreparationHealthAndOperationsToClient() {
        SandboxProviderPreparationContext preparationContext = mock(SandboxProviderPreparationContext.class);
        SandboxProviderRequestContext requestContext = mock(SandboxProviderRequestContext.class);
        SandboxCreateProviderRequest createRequest = new SandboxCreateProviderRequest(
                12L,
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                Duration.ofMinutes(10)
        );
        SandboxPreparedProviderBinding prepared = new SandboxPreparedProviderBinding(
                "e2b",
                E2bProtocolManifest.current().protocolVersion(),
                "json",
                "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                BINDING_DIGEST,
                "scope-1"
        , java.util.Set.of());
        SandboxProviderHealth health = new SandboxProviderHealth(true, "ready");
        SandboxProviderOperationResult accepted = new SandboxProviderOperationResult.Accepted(
                new SandboxProviderReceipt("receipt-1", NOW),
                new SandboxProviderSessionUpdate.Unchanged()
        );
        SandboxFileWatchRequest watchRequest = new SandboxFileWatchRequest(
                new SandboxProviderInstanceReference("instance-1"),
                new SandboxWorkspacePath("tmp/result.txt"),
                false,
                io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchAction.CREATE,
                Optional.empty(),
                0,
                Duration.ZERO
        );

        when(client.prepareCreateBinding(preparationContext, createRequest)).thenReturn(prepared);
        when(client.health(requestContext)).thenReturn(health);
        when(client.create(requestContext, createRequest)).thenReturn(accepted);
        when(client.watch(requestContext, watchRequest)).thenReturn(accepted);

        assertThat(provider.prepareCreateBinding(preparationContext, createRequest)).isSameAs(prepared);
        assertThat(provider.health(requestContext)).isSameAs(health);
        assertThat(provider.create(requestContext, createRequest)).isSameAs(accepted);
        assertThat(provider.watch(requestContext, watchRequest)).isSameAs(accepted);

        verify(client).prepareCreateBinding(preparationContext, createRequest);
        verify(client).health(requestContext);
        verify(client).create(requestContext, createRequest);
        verify(client).watch(requestContext, watchRequest);
    }

    private static E2bSandboxProperties properties() {
        E2bSandboxProperties properties = new E2bSandboxProperties();
        return properties;
    }
}
