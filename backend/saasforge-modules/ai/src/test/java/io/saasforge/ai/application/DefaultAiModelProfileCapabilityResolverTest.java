package io.saasforge.ai.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultAiModelProfileCapabilityResolverTest {

    private final AiModelProfileRegistry registry = mock(AiModelProfileRegistry.class);

    @Test
    void resolvesProfileToExactlyMatchingProviderAndActualImmutableCapabilities() {
        AiModelProfile profile = new AiModelProfile("structured-default", "provider-a", "model-a", 8_000, 1_000);
        AiModelProvider providerA = provider("provider-a", AiProviderCapability.MULTI_MESSAGE);
        AiModelProvider providerB = provider("provider-b", AiProviderCapability.STRUCTURED_OUTPUT);
        when(registry.resolve(1L, "structured-default")).thenReturn(profile);
        AiModelProfileCapabilityResolver resolver =
                new DefaultAiModelProfileCapabilityResolver(registry, List.of(providerA, providerB));

        AiResolvedModelProfile resolved = resolver.resolve(1L, "structured-default");

        assertThat(resolved.profile()).isEqualTo(profile);
        assertThat(resolved.provider()).isSameAs(providerA);
        assertThat(resolved.supportedCapabilities()).containsExactly(AiProviderCapability.MULTI_MESSAGE);
        assertThatThrownBy(() -> resolved.supportedCapabilities().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsDuplicateMissingAndMismatchedProviders() {
        AiModelProvider providerA = provider("provider-a", AiProviderCapability.MULTI_MESSAGE);

        assertThatThrownBy(() -> new DefaultAiModelProfileCapabilityResolver(
                registry,
                List.of(providerA, provider("provider-a", AiProviderCapability.STRUCTURED_OUTPUT))
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate AI provider");

        when(registry.resolve(1L, "missing")).thenReturn(new AiModelProfile("missing", "provider-missing", "model", 1, 1));
        AiModelProfileCapabilityResolver resolver =
                new DefaultAiModelProfileCapabilityResolver(registry, List.of(providerA));
        assertThatThrownBy(() -> resolver.resolve(1L, "missing"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AI provider is not registered");

        assertThatThrownBy(() -> new AiResolvedModelProfile(
                new AiModelProfile("profile", "provider-a", "model", 1, 1),
                provider("provider-b", AiProviderCapability.MULTI_MESSAGE),
                Set.of(AiProviderCapability.MULTI_MESSAGE)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("profile providerCode");
    }

    private static AiModelProvider provider(String providerCode, AiProviderCapability... capabilities) {
        return new AiModelProvider() {
            @Override
            public String providerCode() {
                return providerCode;
            }

            @Override
            public Set<AiProviderCapability> capabilities() {
                return Set.of(capabilities);
            }

            @Override
            public AiModelResponse generate(AiModelRequest request) {
                return new AiModelResponse("request-1", new tools.jackson.databind.json.JsonMapper().createObjectNode(), 0, 0);
            }
        };
    }
}
