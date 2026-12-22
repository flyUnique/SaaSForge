package io.saasforge.app.agent.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.workflow.AgentWorkflowNodeExecutorResolver;
import io.saasforge.app.agent.workflow.AgentWorkflowToolCapabilityDispatcher;
import io.saasforge.app.agent.workflow.AgentWorkflowToolNodeExecutorResolver;
import io.saasforge.app.agent.workflow.DefaultAgentWorkflowToolCapabilityDispatcher;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentWorkflowNodeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(AgentRunSubmissionService.class, () -> mock(AgentRunSubmissionService.class))
            .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
            .withBean(WorkflowRunExecutionAuthorityRepository.class,
                    () -> mock(WorkflowRunExecutionAuthorityRepository.class))
            .withBean(AgentCurrentSecurityContextResolver.class,
                    () -> mock(AgentCurrentSecurityContextResolver.class));

    @Test
    void registersAgentWorkflowNodeResolverWhenAgentRuntimeIsEnabled() {
        contextRunner

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentWorkflowNodeExecutorResolver.class));
    }



    @Test
    void backsOffWhenAgentSubmissionServiceIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)

                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .withBean(WorkflowRunExecutionAuthorityRepository.class,
                        () -> mock(WorkflowRunExecutionAuthorityRepository.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentWorkflowNodeExecutorResolver.class));
    }

    @Test
    void backsOffWhenWorkflowInstanceRepositoryIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)

                .withBean(AgentRunSubmissionService.class, () -> mock(AgentRunSubmissionService.class))
                .withBean(WorkflowRunExecutionAuthorityRepository.class,
                        () -> mock(WorkflowRunExecutionAuthorityRepository.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentWorkflowNodeExecutorResolver.class));
    }

    @Test
    void backsOffWhenWorkflowRunExecutionAuthorityRepositoryIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)

                .withBean(AgentRunSubmissionService.class, () -> mock(AgentRunSubmissionService.class))
                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentWorkflowNodeExecutorResolver.class));
    }

    @Test
    void registersToolNodeResolverWhenWorkflowToolDispatcherIsAvailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(AgentWorkflowToolCapabilityDispatcher.class, () -> command -> {
                    throw new UnsupportedOperationException("test dispatcher");
                })
                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .withBean(WorkflowRunExecutionAuthorityRepository.class,
                        () -> mock(WorkflowRunExecutionAuthorityRepository.class))
                .withBean(AgentCurrentSecurityContextResolver.class,
                        () -> mock(AgentCurrentSecurityContextResolver.class))

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentWorkflowToolNodeExecutorResolver.class)
                        .hasSingleBean(AgentWorkflowToolCapabilityDispatcher.class));
    }

    @Test
    void backsOffToolNodeResolverWhenCurrentSecurityContextResolverIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(AgentWorkflowToolCapabilityDispatcher.class, () -> command -> {
                    throw new UnsupportedOperationException("test dispatcher");
                })
                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .withBean(WorkflowRunExecutionAuthorityRepository.class,
                        () -> mock(WorkflowRunExecutionAuthorityRepository.class))

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentWorkflowToolNodeExecutorResolver.class));
    }

    @Test
    void registersDefaultWorkflowToolDispatcherWhenCapabilityRepositoryIsAvailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowNodeAutoConfiguration.class, io.saasforge.app.agent.config.AgentWorkflowToolNodeAutoConfiguration.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentWorkflowToolCapabilityDispatcher.class)
                        .hasSingleBean(DefaultAgentWorkflowToolCapabilityDispatcher.class));
    }
}
