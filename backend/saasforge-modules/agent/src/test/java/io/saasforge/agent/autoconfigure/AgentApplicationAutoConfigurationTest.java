package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.agent.adapter.asynctask.AsyncTaskAgentRunDispatchAdapter;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.asynctask.core.AsyncJobService;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Clock;
import java.util.function.Supplier;

class AgentApplicationAutoConfigurationTest {

    @Test
    void registersSubmissionServiceWhenRuntimeDependenciesAreAvailable() {
        applicationContext()
                .withBean(AgentRunDispatchPort.class, () -> mock(AgentRunDispatchPort.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunSubmissionService.class)
                                        .hasSingleBean(AgentRunDispatchPort.class)
                                        .hasBean("agentTransactionOperations"));
    }

    @Test
    void registersAsyncTaskDispatchPortWhenAsyncJobServiceIsAvailable() {
        applicationContext()
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunSubmissionService.class)
                                        .hasSingleBean(AgentRunDispatchPort.class)
                                        .getBean(AgentRunDispatchPort.class)
                                        .isInstanceOf(AsyncTaskAgentRunDispatchAdapter.class));
    }

    @Test
    void backsOffWhenRuntimeRepositoriesAreMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(io.saasforge.agent.autoconfigure.AgentRunDispatchAutoConfiguration.class, AgentApplicationAutoConfiguration.class))
                .withBean(PlatformTransactionManager.class, TestTransactionManager::new)
                .withBean(
                        AgentPayloadCodec.class,
                        () -> mock(AgentPayloadCodec.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentRunSubmissionService.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        applicationContext()
                .withBean(AgentRunDispatchPort.class, () -> mock(AgentRunDispatchPort.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunSubmissionService.class)
                                        .hasSingleBean(AgentRunDispatchPort.class)
                                        .hasBean("agentTransactionOperations"));
    }

    private static ApplicationContextRunner applicationContext() {
        ApplicationContextRunner runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(io.saasforge.agent.autoconfigure.AgentRunDispatchAutoConfiguration.class, AgentApplicationAutoConfiguration.class))
                        .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                        .withBean(AgentSessionLeaseRepository.class, () -> mock(AgentSessionLeaseRepository.class))
                        .withBean(
                                AgentThreadRepository.class,
                                () -> mock(AgentThreadRepository.class))
                        .withBean(
                                AgentMessageRepository.class,
                                () -> mock(AgentMessageRepository.class))
                        .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                        .withBean(
                                AgentPayloadCodec.class,
                                () -> mock(AgentPayloadCodec.class))
                        .withBean(PlatformTransactionManager.class, TestTransactionManager::new)
                        .withBean(Clock.class, Clock::systemUTC)
                        .withBean(
                                "agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L);

        return runner;
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() throws TransactionException {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition)
                throws TransactionException {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) throws TransactionException {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) throws TransactionException {}
    }
}
