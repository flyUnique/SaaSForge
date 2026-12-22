package io.saasforge.sandbox.e2b;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class E2bSandboxProviderFaultConformanceTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void mutatingControlFailureWithUnknownAcceptanceIsRedactedAndRetryable() {
        Fixture fixture = fixture();
        SandboxPreparedProviderBinding prepared = fixture.provider.prepareCreateBinding(
                preparationContext(), createRequest());
        when(fixture.control.create(any())).thenThrow(new E2bControlPlaneException(502, true));

        SandboxProviderOperationResult result = fixture.provider.create(
                context(prepared, SCOPE, 7001L), createRequest());

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        SandboxProviderOperationResult.AcceptanceUnknown unknown =
                (SandboxProviderOperationResult.AcceptanceUnknown) result;
        assertThat(unknown.error().category()).isEqualTo(SandboxErrorCategory.ACCEPTANCE_UNKNOWN);
        assertThat(unknown.error().safeMessage()).doesNotContain("secret", "api-key");
    }

    @Test
    void staleScopeFailsBeforeOfficialControlTransport() {
        Fixture fixture = fixture();
        SandboxPreparedProviderBinding prepared = fixture.provider.prepareCreateBinding(
                preparationContext(), createRequest());

        assertThatThrownBy(() -> fixture.provider.create(
                context(prepared, new SandboxRuntimeScope(10L, 3L), 7001L), createRequest()))
                .isInstanceOf(SandboxLeaseLostException.class);
        verifyNoInteractions(fixture.control);
    }

    private static Fixture fixture() {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
        E2bSandboxProperties properties = new E2bSandboxProperties();
        SandboxProviderCredentialPort secrets = new SandboxProviderCredentialPort() {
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
                    SandboxProviderCredentialReference reference,
                    String purpose,
                    Function<byte[], T> action
            ) {
                return action.apply("metadata-tag-secret-value-with-32-bytes".getBytes(StandardCharsets.UTF_8));
            }
        };
        E2bControlPlaneClient control = mock(E2bControlPlaneClient.class);
        E2bProviderBindingCodec bindingCodec = new E2bProviderBindingCodec(objectMapper, properties);
        E2bApiSdkAdapter adapter = new E2bApiSdkAdapter(
                bindingCodec,
                new E2bSessionMaterialCodec(objectMapper),
                control,
                mock(E2bProcessConnectClient.class),
                mock(E2bFilesystemConnectClient.class),
                mock(E2bEnvdRestClient.class),
                secrets,
                mock(SandboxPortLeaseAuthority.class),
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC));
        return new Fixture(new E2bSandboxProvider(adapter, properties, bindingCodec, secrets), control);
    }

    private static SandboxProviderPreparationContext preparationContext() {
        return new SandboxProviderPreparationContext(
                SCOPE, 7001L, 9001L, DIGEST, "idem-9001", NOW, NOW.plusSeconds(60),
                "{\"controlBaseUri\":\"https://api.e2b.app\",\"apiKeyReference\":\"secret/e2b-api\",\"templateId\":\"template-v1\"}");
    }

    private static SandboxCreateProviderRequest createRequest() {
        return new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofMinutes(30));
    }

    private static SandboxProviderRequestContext context(
            SandboxPreparedProviderBinding prepared,
            SandboxRuntimeScope scope,
            Long sandboxId
    ) {
        return new SandboxProviderRequestContext(
                scope,
                new SandboxProviderOperationIdentity(
                        9001L, SandboxOperationType.SANDBOX_CREATE, sandboxId, "idem-9001", DIGEST),
                DIGEST, DIGEST, prepared, new TestSandboxProviderEffectRecorder(), Optional.empty(), Optional.empty(),
                "lease-9001", 7L, NOW, NOW.plusSeconds(60));
    }

    private record Fixture(E2bSandboxProvider provider, E2bControlPlaneClient control) {
    }
}
