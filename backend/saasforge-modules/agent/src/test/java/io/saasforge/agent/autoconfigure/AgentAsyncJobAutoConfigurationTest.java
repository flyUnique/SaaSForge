package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHandler;
import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHook;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AgentAsyncJobAutoConfigurationTest {

    @Test
    void registersHandlerAndHookWhenRunnerAndControlServicesAreAvailable() {
        asyncJobContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunAsyncJobHandler.class)
                                        .hasSingleBean(AgentRunAsyncJobHook.class)
                                        .hasSingleBean(AsyncJobHandler.class)
                                        .hasSingleBean(AsyncJobHook.class)
                                        .getBean(AsyncJobHandler.class)
                                        .extracting(AsyncJobHandler::jobType)
                                        .isEqualTo(AgentRunJobConstants.JOB_TYPE));
    }

    @Test
    void keepsHandlerAndHookAvailableWhenAiDebuggingIsNotConfigured() {
        asyncJobContextWithoutAiLifecycle()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunAsyncJobHandler.class)
                                        .hasSingleBean(AgentRunAsyncJobHook.class));
    }

    @Test
    void backsOffWithoutRunner() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentAsyncJobAutoConfiguration.class))

                .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                .withBean(
                        AgentRunResumeCoordinator.class,
                        () -> mock(AgentRunResumeCoordinator.class))
                .withBean(
                        AgentRunDeliveryReconciliationService.class,
                        () -> mock(AgentRunDeliveryReconciliationService.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentRunAsyncJobHandler.class)
                                        .doesNotHaveBean(AgentRunAsyncJobHook.class));
    }

    private static ApplicationContextRunner asyncJobContext() {
        return asyncJobContextWithoutAiLifecycle()
                .withBean(
                        AiInvocationLifecycleService.class,
                        () -> mock(AiInvocationLifecycleService.class));
    }

    private static ApplicationContextRunner asyncJobContextWithoutAiLifecycle() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentAsyncJobAutoConfiguration.class))

                .withBean(AgentExecutionPort.class, () -> mock(AgentExecutionPort.class))
                .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                .withBean(
                        AgentRunResumeCoordinator.class,
                        () -> mock(AgentRunResumeCoordinator.class))
                .withBean(
                        AgentRunDeliveryReconciliationService.class,
                        () -> mock(AgentRunDeliveryReconciliationService.class));
    }
}
