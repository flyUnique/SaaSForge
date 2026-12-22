package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.security.AgentManagementAccess;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {AgentFoundationAutoConfiguration.class, AgentPersistenceAutoConfiguration.class})
@ConditionalOnBean(value = {io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, AgentCapabilityRepository.class, Clock.class, ObjectMapper.class},
        name = {"agentTransactionOperations", "agentIdSupplier"})
public class AgentCapabilityPublicationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    AgentCapabilityPublicationService agentCapabilityPublicationService(AgentCapabilityRepository repository,
            ObjectProvider<LocalTrustedCapabilityHandler> handlers,
            ObjectProvider<AgentCapabilityPublicationValidator> targetValidators, ObjectMapper mapper,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids, Clock clock,
            io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections, AgentManagementAccess access) {
        return new AgentCapabilityPublicationService(repository, handlers.orderedStream().toList(),
                targetValidators.orderedStream().toList(), mapper, transactions, ids, clock, selections, access);
    }
}
