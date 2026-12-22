package io.saasforge.agent.application.capability;

import io.saasforge.agent.autoconfigure.AgentCapabilityDeploymentAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentLocalCapabilityDeploymentAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentTarget;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CapabilityDeploymentConfigurationTest {
    @Test void absentTargetBacksOffAndOneHandlerCreatesOneComposite() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AgentLocalCapabilityDeploymentAutoConfiguration.class, AgentCapabilityDeploymentAutoConfiguration.class));
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentCapabilityDeploymentPort.class));
        runner.withBean(LocalTrustedCapabilityHandler.class, () -> mock(LocalTrustedCapabilityHandler.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentCapabilityDeploymentTarget.class).hasSingleBean(AgentCapabilityDeploymentPort.class));
    }
    @Test void explicitDeploymentPortIsPreserved() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentLocalCapabilityDeploymentAutoConfiguration.class,
                AgentCapabilityDeploymentAutoConfiguration.class))
                .withBean(LocalTrustedCapabilityHandler.class, () -> mock(LocalTrustedCapabilityHandler.class))
                .withBean(AgentCapabilityDeploymentPort.class, () -> mock(AgentCapabilityDeploymentPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentCapabilityDeploymentPort.class));
    }
}
