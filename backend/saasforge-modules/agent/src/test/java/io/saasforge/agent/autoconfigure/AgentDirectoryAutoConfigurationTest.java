package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.directory.AgentDirectoryService;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.security.AuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentDirectoryAutoConfigurationTest {
    @Test
    void activatesWithPersistenceAndNativePublicationLock() {
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentFoundationAutoConfiguration.class,
                        AgentDirectoryAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AuthorizationPort.class, () -> mock(AuthorizationPort.class))
                .withBean("agentTransactionOperations", TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L);
        runner.run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(AgentDirectoryService.class));
        runner.withBean(AgentPublicationSelectionPort.class, () -> mock(AgentPublicationSelectionPort.class))
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(AgentDirectoryRepository.class)
                        .hasSingleBean(AgentDirectoryService.class)
                        .hasSingleBean(io.saasforge.agent.application.directory.AgentDraftDeletionService.class)
                        .hasSingleBean(io.saasforge.agent.port.metadata.AgentDraftDeletionRepository.class)
                        .hasSingleBean(io.saasforge.agent.application.directory.AgentLifecycleService.class)
                        .hasSingleBean(io.saasforge.agent.port.metadata.AgentLifecycleRepository.class));
    }
}
