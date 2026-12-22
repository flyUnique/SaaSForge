package io.saasforge.app.agent.schedule;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentScheduleConfigurationTest {

    @Test
    void registersSharedScheduleDispatchAndAsyncRetryHandlerWhenDependenciesExist() {
        context(true).run(result -> assertThat(result)
                .hasNotFailed()
                .hasSingleBean(AgentScheduleBindingRepository.class)
                .hasSingleBean(AgentRunScheduledTaskHandler.class)
                .hasSingleBean(AgentScheduleAsyncJobHandler.class)
                .hasSingleBean(AgentScheduleService.class));
    }

    @Test
    void leavesDispatchServicesAbsentWhenAgentRuntimeIsIncomplete() {
        context(false).run(result -> assertThat(result)
                .hasNotFailed()
                .hasSingleBean(AgentScheduleBindingRepository.class)
                .doesNotHaveBean(AgentRunScheduledTaskHandler.class)
                .doesNotHaveBean(AgentScheduleAsyncJobHandler.class)
                .doesNotHaveBean(AgentScheduleService.class));
    }

    @Test
    void doesNotRegisterDispatchWithoutTheThreadRepositoryForRecovery() {
        context(true, false).run(result -> assertThat(result)
                .hasNotFailed()
                .doesNotHaveBean(AgentRunScheduledTaskHandler.class)
                .doesNotHaveBean(AgentScheduleAsyncJobHandler.class));
    }

    private static ApplicationContextRunner context(boolean includeSubmissionService) {
        return context(includeSubmissionService, true);
    }

    private static ApplicationContextRunner context(boolean includeSubmissionService, boolean includeThreads) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentScheduleConfiguration.class))

                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ScheduledTaskDefinitionService.class, () -> mock(ScheduledTaskDefinitionService.class))
                .withBean(ScheduledTaskScheduleService.class, () -> mock(ScheduledTaskScheduleService.class))
                .withBean(ScheduledTaskDefinitionRepository.class,
                        () -> mock(ScheduledTaskDefinitionRepository.class))
                .withBean(AgentAliasRepository.class, () -> mock(AgentAliasRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentPayloadCodec.class,
                        () -> mock(AgentPayloadCodec.class))
                .withBean(AgentCurrentSecurityContextResolver.class,
                        () -> mock(AgentCurrentSecurityContextResolver.class))
                .withBean("agentTransactionOperations", TransactionOperations.class,
                        () -> mock(TransactionOperations.class))
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L);
        if (includeSubmissionService) {
            runner = runner.withBean(AgentRunSubmissionService.class, () -> mock(AgentRunSubmissionService.class));
        }
        if (includeThreads) {
            runner = runner.withBean(AgentThreadRepository.class, () -> mock(AgentThreadRepository.class));
        }
        return runner;
    }
}
