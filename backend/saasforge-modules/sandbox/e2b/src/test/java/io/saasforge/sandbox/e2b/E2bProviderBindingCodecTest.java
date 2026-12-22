package io.saasforge.sandbox.e2b;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class E2bProviderBindingCodecTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final E2bProviderBindingCodec codec = new E2bProviderBindingCodec(
            objectMapper, properties());

    @Test
    void refusesUnknownRouteFields() {
        var context = preparationContext(
                "{\"controlBaseUri\":\"https://api.e2b.app\",\"apiKeyReference\":\"secret/e2b-api\","
                        + "\"templateId\":\"template-v1\",\"endpoint\":\"http://169.254.169.254/latest/meta-data\"}");

        assertThatThrownBy(() -> codec.prepareCreateBinding(context, createRequest()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("endpoint");
    }

    @Test
    void preparedBindingUsesPlainRecoveryIdentityAndOnlyControlSecretReference() throws Exception {
        SandboxPreparedProviderBinding first = codec.prepareCreateBinding(preparationContext(), createRequest());
        SandboxPreparedProviderBinding second = codec.prepareCreateBinding(preparationContext(), createRequest());
        JsonNode payload = objectMapper.readTree(first.canonicalPayload());

        assertThat(first).isEqualTo(second);
        assertThat(first.format()).isEqualTo(E2bProviderBindingCodec.FORMAT);
        assertThat(first.protocolVersion()).isEqualTo(E2bProtocolManifest.current().protocolVersion());
        assertThat(first.providerScopeTag()).isEqualTo("10.2.7001");
        assertThat(payload.path("tenantId").asLong()).isEqualTo(10L);
        assertThat(payload.path("sourceAppId").asLong()).isEqualTo(2L);
        assertThat(payload.path("logicalSandboxId").asLong()).isEqualTo(7001L);
        assertThat(payload.path("templateId").asText()).isEqualTo("template-v1");
        assertThat(payload.path("apiKeyReference").asText()).isEqualTo("secret/e2b-api");
        assertThat(payload.has("metadataTagKeyReference")).isFalse();
        assertThat(codec.resourceAttemptTag(
                SCOPE,
                7001L,
                first.digest(),
                new SandboxProviderResourceAttempt(
                        SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                        9001L,
                        SandboxOperationType.SANDBOX_CREATE,
                        DIGEST)))
                .isEqualTo("7001.9001");
        assertThat(new String(first.canonicalPayload(), StandardCharsets.UTF_8))
                .doesNotContain("api-secret-value", "metadata-tag-secret-value", "operationId", "idempotencyKey");
    }

    @Test
    void rejectsCrossScopeOrSandboxContextBeforeTransport() {
        SandboxPreparedProviderBinding prepared = codec.prepareCreateBinding(preparationContext(), createRequest());

        assertThatThrownBy(() -> codec.validate(context(prepared, new SandboxRuntimeScope(10L, 3L), 7001L)))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThatThrownBy(() -> codec.validate(context(prepared, SCOPE, 7002L)))
                .isInstanceOf(SandboxLeaseLostException.class);
    }

    @Test
    void restoresPinnedControlOriginAndTemplateFromPreparedBinding() {
        SandboxPreparedProviderBinding prepared = codec.prepareCreateBinding(preparationContext(), createRequest());

        E2bProviderBindingCodec.ValidatedBinding binding = codec.validate(context(prepared, SCOPE, 7001L));

        assertThat(binding.controlBaseUri()).isEqualTo(URI.create("https://api.e2b.app"));
        assertThat(binding.templateId()).isEqualTo("template-v1");
        assertThat(binding.logicalSandboxId()).isEqualTo(7001L);
    }

    private static E2bSandboxProperties properties() {
        E2bSandboxProperties properties = new E2bSandboxProperties();
        return properties;
    }

    private static SandboxProviderPreparationContext preparationContext() {
        return preparationContext("{\"controlBaseUri\":\"https://api.e2b.app\",\"apiKeyReference\":\"secret/e2b-api\",\"templateId\":\"template-v1\"}");
    }

    private static SandboxProviderPreparationContext preparationContext(String route) {
        return new SandboxProviderPreparationContext(
                SCOPE, 7001L, 9001L, DIGEST, "idem-9001", NOW, NOW.plusSeconds(60), route);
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
}
