package io.saasforge.ai.autoconfigure;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiPropertiesTest {

    @Test
    void bindsExplicitInputModalitiesAndMediaTokenReserves() {
        var source = new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(java.util.Map.of(
                "saasforge.ai.model-profiles.vision.model", "vision",
                "saasforge.ai.model-profiles.vision.max-input-tokens", "64000",
                "saasforge.ai.model-profiles.vision.max-output-tokens", "4096",
                "saasforge.ai.model-profiles.vision.input-modalities[0]", "TEXT",
                "saasforge.ai.model-profiles.vision.input-modalities[1]", "IMAGE",
                "saasforge.ai.model-profiles.vision.input-modalities[2]", "AUDIO",
                "saasforge.ai.model-profiles.vision.image-input-token-reserve", "5000",
                "saasforge.ai.model-profiles.vision.audio-input-token-reserve", "9000"));
        var properties = new org.springframework.boot.context.properties.bind.Binder(source)
                .bind("saasforge.ai", org.springframework.boot.context.properties.bind.Bindable.of(AiProperties.class))
                .orElseThrow(IllegalStateException::new);
        var profile = properties.getModelProfiles().get("vision");
        assertThat(profile.isInvalid()).isFalse();
        assertThat(profile.getInputModalities()).containsExactlyInAnyOrder(
                io.saasforge.ai.core.AiInputModality.TEXT, io.saasforge.ai.core.AiInputModality.IMAGE,
                io.saasforge.ai.core.AiInputModality.AUDIO);
        assertThat(profile.getImageInputTokenReserve()).isEqualTo(5000);
        assertThat(profile.getAudioInputTokenReserve()).isEqualTo(9000);
        source.put("saasforge.ai.model-profiles.vision.input-modalities[2]", "BINARY");
        assertThatThrownBy(() -> new org.springframework.boot.context.properties.bind.Binder(source)
                .bind("saasforge.ai", org.springframework.boot.context.properties.bind.Bindable.of(AiProperties.class)))
                .isInstanceOf(org.springframework.boot.context.properties.bind.BindException.class);
    }

    @Test
    void acceptsEnabledOpenAiCompatibleConfigurationWithHttpEndpoint() {
        AiProperties properties = validEnabledProperties();
        properties.getOpenaiCompatible().setBaseUrl("http://model.internal/v1");

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void acceptsVendorProviderWithOpenAiCompatibleProtocol() {
        AiProperties properties = validEnabledProperties();
        properties.setProvider("oneapi");

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsBlankVendorProviderWhenEnabled() {
        AiProperties properties = validEnabledProperties();
        properties.setProvider(" ");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("provider");
    }

    @Test
    void rejectsUnsupportedProtocol() {
        AiProperties properties = validEnabledProperties();
        properties.setProtocol("anthropic");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("protocol");
    }

    @Test
    void acceptsDisabledConfigurationWithoutProviderOrCredentials() {
        AiProperties properties = new AiProperties();

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void acceptsManagedFunctionProtocolWithoutJavaOpenaiCredentials() {
        AiProperties properties = validEnabledProperties();
        properties.setProtocol(AiProperties.PROTOCOL_MANAGED_FUNCTION);
        properties.getOpenaiCompatible().setBaseUrl(null);
        properties.getOpenaiCompatible().setProviderId(null);

        assertThatCode(properties::validate).doesNotThrowAnyException();
        assertThat(properties.getManagedFunction().getFunctionCode()).isEqualTo("ai.chat-completion");
    }

    @Test
    void rejectsManagedFunctionProtocolWithBlankFunctionCode() {
        AiProperties properties = validEnabledProperties();
        properties.setProtocol(AiProperties.PROTOCOL_MANAGED_FUNCTION);
        properties.getManagedFunction().setFunctionCode(" ");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("function-code");
    }

    @Test
    void acceptsGovernedResponseRetention() {
        AiProperties properties = validEnabledProperties();
        properties.setGovernedResponseRetention(Duration.ofDays(45));

        assertThatCode(properties::validate).doesNotThrowAnyException();
        assertThat(properties.getGovernedResponseRetention()).isEqualTo(Duration.ofDays(45));

        AiProperties defaults = validEnabledProperties();
        assertThat(defaults.getGovernedResponseRetention()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void permitsEmptyDeploymentCatalogWithValidGateway() {
        AiProperties properties = validEnabledProperties();
        properties.getModelProfiles().clear();
        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void permitsBlankOptionalPresetTemplatesWithValidGateway() {
        AiProperties properties = validEnabledProperties();
        properties.getModelProfiles().get("structured-default").setModel(" ");
        properties.getModelProfiles().put("multimodal-default", new AiProperties.ModelProfile());
        assertThatCode(properties::validate).doesNotThrowAnyException();
        assertThat(new io.saasforge.ai.adapter.config.PropertiesAiModelProfileRegistry(properties).listAvailable(1L)).isEmpty();
        properties.getOpenaiCompatible().setProviderId(null);
        assertThatThrownBy(properties::validate).hasMessageContaining("provider registration");
    }

    @Test
    void rejectsInvalidExplicitlyNamedModelAlongsideBlankOptionalTemplates() {
        AiProperties properties = validEnabledProperties();
        properties.getModelProfiles().put("optional", new AiProperties.ModelProfile());
        properties.getModelProfiles().get("structured-default").setMaxInputTokens(0);
        assertThatThrownBy(properties::validate).hasMessageContaining("model profile is invalid");
    }

    private static AiProperties validEnabledProperties() {
        AiProperties properties = new AiProperties();
        properties.setEnabled(true);
        properties.setProvider("oneapi");
        properties.setProtocol(AiProperties.PROTOCOL_OPENAI_COMPATIBLE);
        properties.getOpenaiCompatible().setBaseUrl("https://model.example/v1");
        properties.getOpenaiCompatible().setProviderId(1L);
        AiProperties.ModelProfile profile = new AiProperties.ModelProfile();
        profile.setModel("gpt-test");
        profile.setMaxInputTokens(16000);
        profile.setMaxOutputTokens(2000);
        properties.getModelProfiles().put("structured-default", profile);
        return properties;
    }
}
