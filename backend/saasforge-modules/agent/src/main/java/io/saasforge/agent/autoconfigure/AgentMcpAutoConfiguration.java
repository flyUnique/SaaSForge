package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.security.AgentManagementAccess;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.mcp.AgentMcpConnectionService;
import io.saasforge.agent.application.runtime.McpCapabilityExecutor;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpCredentialManager;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import io.saasforge.agent.application.mcp.AgentMcpDiscoveryService;
import io.saasforge.agent.application.mcp.AgentMcpToolPublicationService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        AgentFoundationAutoConfiguration.class,
        AgentPersistenceAutoConfiguration.class
})
@ConditionalOnBean({
        AgentMcpConnectionRepository.class,
        TransactionOperations.class,
        Clock.class
})
public class AgentMcpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentMcpConnectionService agentMcpConnectionService(
            AgentMcpConnectionRepository connections,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            ObjectProvider<AgentMcpClient> clients, ObjectProvider<AgentMcpCredentialManager> credentials
    ) {
        return new AgentMcpConnectionService(connections, transactions, idSupplier, clock, clients::getIfAvailable,
                credentials.getIfAvailable(() -> AgentMcpCredentialManager.UNCONFIGURED));
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMcpDiscoveryService agentMcpDiscoveryService(AgentMcpConnectionRepository connections,
            ObjectProvider<AgentMcpClient> clients,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids, Clock clock) {
        return new AgentMcpDiscoveryService(connections, clients::getIfAvailable, transactions, ids, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentCapabilityRepository.class, io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class})
    public AgentMcpToolPublicationService agentMcpToolPublicationService(AgentMcpConnectionRepository connections,
            AgentCapabilityRepository capabilities, ObjectProvider<AgentMcpClient> clients,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids, Clock clock,
            io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections, AgentManagementAccess access) {
        return new AgentMcpToolPublicationService(connections, capabilities, clients::getIfAvailable,
                transactions, ids, clock, selections, access);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
            AgentMcpClient.class,
            ObjectMapper.class
    })
    public McpCapabilityExecutor mcpCapabilityExecutor(
            AgentMcpConnectionRepository connections,
            AgentMcpClient client,
            ObjectMapper objectMapper
    ) {
        return new McpCapabilityExecutor(connections, client, objectMapper);
    }
}
