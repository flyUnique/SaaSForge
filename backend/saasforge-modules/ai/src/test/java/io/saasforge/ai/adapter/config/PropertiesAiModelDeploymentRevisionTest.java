package io.saasforge.ai.adapter.config;

import io.saasforge.ai.autoconfigure.AiProperties;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PropertiesAiModelDeploymentRevisionTest {
    @Test
    void capturesDeploymentDriftWhileCredentialsRemainOwnedByTheTarget() {
        var properties = configured();
        var revisions = new PropertiesAiModelDeploymentRevision(properties);
        String revision = revisions.revision(1L, 1L, "analysis");
        assertThat(revision).matches("[0-9a-f]{64}");
        properties.getOpenaiCompatible().setProviderId(2L);
        assertThat(revisions.revision(1L, 1L, "analysis")).isNotEqualTo(revision);
        properties.getOpenaiCompatible().setBaseUrl("https://other.example.test/v1");
        assertThat(revisions.revision(1L, 1L, "analysis")).isNotEqualTo(revision);
        assertThat(revisions.revision(1L, 1L, "new-managed-model")).isEqualTo(revisions.revision(1L, 1L, "analysis"));
        properties.getModelProfiles().clear();
        assertThat(revisions.revision(1L, 1L, "new-managed-model")).isNotBlank();
    }
    @Test
    void disabledDeploymentCannotProduceCurrentBindingEvidence() {
        var properties = configured(); properties.setEnabled(false);
        assertThatThrownBy(() -> new PropertiesAiModelDeploymentRevision(properties).revision(1L, 1L, "analysis"))
                .hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
    }
    private AiProperties configured() {
        var properties = new AiProperties(); properties.setEnabled(true); properties.setProvider("target");
        properties.getOpenaiCompatible().setBaseUrl("https://provider.example.test/v1");
        properties.getOpenaiCompatible().setProviderId(1L);
        var profile = new AiProperties.ModelProfile(); profile.setModel("target-model");
        profile.setMaxInputTokens(16000); profile.setMaxOutputTokens(2000);
        properties.setModelProfiles(Map.of("analysis", profile));
        return properties;
    }
}
