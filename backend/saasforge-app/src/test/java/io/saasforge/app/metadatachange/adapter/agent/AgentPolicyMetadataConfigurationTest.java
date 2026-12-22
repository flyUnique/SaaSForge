package io.saasforge.app.metadatachange.adapter.agent;

import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.app.metadatachange.config.AgentPolicyMetadataVersionConfiguration;
import io.saasforge.app.metadatapublication.adapter.intelligence.AgentPolicyPublicationProvider;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentPolicyMetadataConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentPolicyMetadataVersionConfiguration.class))
            .withBean(MetadataSnapshotCodec.class, MetadataSnapshotCodec::new)
            .withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class));
    @Test void bothNativeProvidersAssembleWithTheirOwner() {
        runner.withBean(AgentPolicyRepository.class, () -> mock(AgentPolicyRepository.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AgentPolicyMetadataVersionProvider.class)
                    .hasSingleBean(AgentPolicyPublicationProvider.class);
        });
    }
    @Test void noPolicyOwnerMeansNoPublicationClaim() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentPolicyPublicationProvider.class));
    }
}
