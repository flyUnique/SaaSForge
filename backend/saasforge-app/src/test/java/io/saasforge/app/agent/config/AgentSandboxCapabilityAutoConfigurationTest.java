package io.saasforge.app.agent.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.app.agent.sandbox.AgentSandboxCapabilityExecutor;
import io.saasforge.app.agent.sandbox.AgentSandboxCapabilityPublicationValidator;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentSandboxCapabilityAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentSandboxCapabilityAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(SandboxExecutionFacade.class, () -> mock(SandboxExecutionFacade.class));

    @Test
    void registersSandboxCapabilityExecutorWhenSandboxFacadeExists() {
        contextRunner

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentSandboxCapabilityExecutor.class)
                        .hasSingleBean(CapabilityExecutor.class));
    }

    @Test
    void backsOffWhenSandboxExecutionFacadeIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentSandboxCapabilityAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentSandboxCapabilityExecutor.class));
    }

    @Test
    void registersPublicationAdmissionOnlyWhenItsScopedResourcesAndRuntimeExist() {
        contextRunner.withBean(SandboxRouteResolver.class, () -> mock(SandboxRouteResolver.class))
                .withBean(SandboxProviderRegistry.class, () -> mock(SandboxProviderRegistry.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(AgentSandboxCapabilityPublicationValidator.class));
        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(AgentSandboxCapabilityPublicationValidator.class));
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentSandboxCapabilityAutoConfiguration.class))
                .withBean(SandboxRouteResolver.class, () -> mock(SandboxRouteResolver.class))
                .withBean(SandboxProviderRegistry.class, () -> mock(SandboxProviderRegistry.class))
                .run(context -> assertThat(context).doesNotHaveBean(AgentSandboxCapabilityPublicationValidator.class));
    }
}
