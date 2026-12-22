package io.saasforge.app.workflow.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.workflow.sandbox.WorkflowSandboxNodeExecutorResolver;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowSandboxNodeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowSandboxNodeAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(SandboxExecutionFacade.class, () -> mock(SandboxExecutionFacade.class))
            .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class));

    @Test
    void registersSandboxWorkflowNodeResolverWhenSandboxFacadeIsAvailable() {
        contextRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(WorkflowSandboxNodeExecutorResolver.class));
    }

    @Test
    void backsOffWhenSandboxExecutionFacadeIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WorkflowSandboxNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(WorkflowSandboxNodeExecutorResolver.class));
    }

    @Test
    void backsOffWhenWorkflowInstanceRepositoryIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WorkflowSandboxNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(SandboxExecutionFacade.class, () -> mock(SandboxExecutionFacade.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(WorkflowSandboxNodeExecutorResolver.class));
    }
}
