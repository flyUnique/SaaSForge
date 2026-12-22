package io.saasforge.ai.adapter.config;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiModelProfile;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PropertiesAiModelProfileRegistryTest {

    @Test
    void resolvesConfiguredProfileWithDeploymentProviderAndSortedPublicList() {
        AiProperties properties = new AiProperties();
        properties.setProvider("oneapi");
        properties.setModelProfiles(Map.of(
                "structured-default", profile("qwen-structured", 16_000, 2_000),
                "agent-default", profile("qwen-agent", 64_000, 4_000)
        ));
        PropertiesAiModelProfileRegistry registry = new PropertiesAiModelProfileRegistry(properties);

        assertThat(registry.resolve(1L, "structured-default"))
                .isEqualTo(new AiModelProfile("structured-default", "oneapi", "qwen-structured", 16_000, 2_000));
        assertThat(registry.listAvailable(1L))
                .extracting(AiModelProfile::code)
                .containsExactly("agent-default", "structured-default");
    }

    @Test
    void modalitiesAreExplicitAndInvalidMediaReservesCannotEnterTheCatalog() {
        var configured = profile("vision", 64000, 4096);
        configured.setInputModalities(java.util.Set.of(io.saasforge.ai.core.AiInputModality.TEXT,
                io.saasforge.ai.core.AiInputModality.IMAGE));
        configured.setImageInputTokenReserve(6000);
        var properties = new AiProperties();
        properties.setProvider("oneapi");
        properties.setModelProfiles(Map.of("vision", configured));
        var registry = new PropertiesAiModelProfileRegistry(properties);
        assertThat(registry.resolve(1L, "vision").inputModalities())
                .containsExactlyInAnyOrder(io.saasforge.ai.core.AiInputModality.TEXT,
                        io.saasforge.ai.core.AiInputModality.IMAGE);
        assertThat(registry.resolve(1L, "vision").imageInputTokenReserve()).isEqualTo(6000);
        configured.setImageInputTokenReserve(0);
        assertThat(registry.listAvailable(1L)).isEmpty();
        assertThatThrownBy(() -> registry.resolve(1L, "vision")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownOrInvalidProfileCodes() {
        AiProperties properties = new AiProperties();
        properties.setProvider("oneapi");
        properties.setModelProfiles(Map.of("structured-default", profile("qwen", 16_000, 2_000)));
        PropertiesAiModelProfileRegistry registry = new PropertiesAiModelProfileRegistry(properties);

        assertThatThrownBy(() -> registry.resolve(1L, "missing"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AI model profile is unavailable");

        assertThat(new PropertiesAiModelProfileRegistry(new AiProperties()).listAvailable(1L)).isEmpty();
    }

    private static AiProperties.ModelProfile profile(String model, int maxInputTokens, int maxOutputTokens) {
        AiProperties.ModelProfile profile = new AiProperties.ModelProfile();
        profile.setModel(model);
        profile.setMaxInputTokens(maxInputTokens);
        profile.setMaxOutputTokens(maxOutputTokens);
        return profile;
    }
}
