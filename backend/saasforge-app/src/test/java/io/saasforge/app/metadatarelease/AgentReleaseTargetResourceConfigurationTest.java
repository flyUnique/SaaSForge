package io.saasforge.app.metadatarelease;

import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseTargetResourceAdapter;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.app.metadatarelease.config.AgentReleaseTargetResourceConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentReleaseTargetResourceConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
            AgentReleaseInstallationAutoConfiguration.class, AgentReleaseTargetResourceConfiguration.class));
    @Test void missingRealDeploymentsDoesNotCreateAResourcePort() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleaseResourcePort.class));
    }
    @Test void nativePortIsRegisteredFromActualBindingResolvers() {
        supplied().run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentReleaseResourcePort.class)
                .hasSingleBean(AgentReleaseTargetResourceAdapter.class));
    }
    @Test void explicitDeploymentPortIsRespected() {
        var port = mock(AgentReleaseResourcePort.class);
        supplied().withBean(AgentReleaseResourcePort.class, () -> port).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AgentReleaseResourcePort.class);
            assertThat(context.getBean(AgentReleaseResourcePort.class)).isSameAs(port);
            assertThat(context).doesNotHaveBean(AgentReleaseTargetResourceAdapter.class);
        });
    }
    private ApplicationContextRunner supplied() {
        return runner.withBean(ModelProfileBindingResolver.class, () -> mock(ModelProfileBindingResolver.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class));
    }
}
