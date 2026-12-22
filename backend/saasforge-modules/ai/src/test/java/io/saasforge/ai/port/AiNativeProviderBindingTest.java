package io.saasforge.ai.port;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiNativeProviderBindingTest {
    @Test void actualImmutableTransportHasOpaqueConfigurationAndItsRealImplementationClosure() {
        var first = provider("https://synthetic.test/v1", "synthetic-key-one");
        var same = provider("https://synthetic.test/v1/", "synthetic-key-one");
        var changedEndpoint = provider("https://other-synthetic.test/v1", "synthetic-key-one");
        var changedCredential = provider("https://synthetic.test/v1", "synthetic-key-two");
        var binding = first.nativeBinding().orElseThrow();
        assertThat(binding.schemaVersion()).isEqualTo(AiNativeProviderBinding.VERSION);
        assertThat(binding.providerCode()).isEqualTo(first.providerCode());
        assertThat(binding.configurationDigest()).matches("[a-f0-9]{64}");
        assertThat(binding.configurationDigest()).isEqualTo(same.nativeBinding().orElseThrow().configurationDigest())
                .isNotEqualTo(changedEndpoint.nativeBinding().orElseThrow().configurationDigest())
                .isEqualTo(changedCredential.nativeBinding().orElseThrow().configurationDigest());
        assertThat(binding.implementationDependencies()).containsEntry("provider", OpenAiCompatibleModelProvider.class)
                .containsEntry("jackson-databind", tools.jackson.databind.ObjectMapper.class);
        assertThat(binding.toString()).doesNotContain("synthetic-key", "https://synthetic.test", "https://other-synthetic.test");
    }
    @Test void aCustomProviderDoesNotClaimNativeQualificationWithoutAnExplicitOwnerBinding() {
        AiModelProvider provider = new AiModelProvider() {
            public String providerCode() { return "custom"; }
            public Set<AiProviderCapability> capabilities() { return Set.of(); }
            public AiModelResponse generate(AiModelRequest request) { throw new AssertionError("metadata only"); }
        };
        assertThat(provider.nativeBinding()).isEmpty();
    }
    @Test void typedBindingsRequireTheActualImplementationClosure() {
        assertThatThrownBy(() -> new AiNativeProviderBinding(AiNativeProviderBinding.VERSION, "openai-compatible", "a".repeat(64), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiNativeProviderBinding("untyped", "openai-compatible", "a".repeat(64), Map.of("provider", getClass())))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private OpenAiCompatibleModelProvider provider(String endpoint, String credential) {
        return OpenAiCompatibleModelProvider.forLocalFunction(OpenAiCompatibleModelProvider.PROTOCOL_CODE, HttpClient.newHttpClient(), new JsonMapper(), URI.create(endpoint), credential);
    }
}
