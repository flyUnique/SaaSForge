package io.saasforge.agent.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentCapabilityPublicationAutoConfigurationTest {
    @Test void registersFromOwnerDependenciesWithoutRequiringItsOwnServiceBean() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentFoundationAutoConfiguration.class,
                        AgentCapabilityPublicationAutoConfiguration.class))
                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean("agentTransactionOperations", TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean("agentIdSupplier", Supplier.class, () -> new AtomicLong(100)::incrementAndGet)

                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context).hasSingleBean(AgentCapabilityPublicationService.class));
    }
}
