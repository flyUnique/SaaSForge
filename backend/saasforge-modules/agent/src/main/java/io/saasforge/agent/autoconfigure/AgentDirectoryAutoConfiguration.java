package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository;
import io.saasforge.agent.adapter.persistence.directory.JdbcAgentDraftDeletionRepository;
import io.saasforge.agent.application.directory.AgentDraftDeletionService;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository;
import io.saasforge.agent.adapter.persistence.directory.JdbcAgentLifecycleRepository;
import io.saasforge.agent.application.directory.AgentLifecycleService;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentMcpBindingHistory;
import io.saasforge.agent.application.directory.AgentDirectoryService;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.application.security.AgentManagementAccess;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {AgentFoundationAutoConfiguration.class, AgentPersistenceAutoConfiguration.class},
        afterName = "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration")
@ConditionalOnBean({AgentPublicationSelectionPort.class, JdbcTemplate.class, TransactionOperations.class, Clock.class})
public class AgentDirectoryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentDirectoryRepository agentDirectoryRepository(JdbcTemplate jdbc) {
        return new JdbcAgentDirectoryRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentDirectoryService agentDirectoryService(AgentDirectoryRepository directories,
            AgentPublicationSelectionPort selections,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock, AgentManagementAccess access) {
        return new AgentDirectoryService(directories, selections, transactions, ids, clock, access);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentLifecycleRepository agentLifecycleRepository(JdbcTemplate jdbc,
            org.springframework.beans.factory.ObjectProvider<AgentMcpBindingHistory> credentials) {
        // Without the owning credential adapter, MCP removal must fail closed.
        return new JdbcAgentLifecycleRepository(jdbc, credentials.getIfAvailable(() -> (owner, id) -> true));
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentLifecycleService agentLifecycleService(AgentDirectoryService directories, AgentDirectoryRepository rows,
            AgentLifecycleRepository lifecycle, AgentPublicationSelectionPort selections,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids, Clock clock) {
        return new AgentLifecycleService(directories, rows, lifecycle, selections, transactions, ids, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentDraftDeletionRepository agentDraftDeletionRepository(JdbcTemplate jdbc) {
        return new JdbcAgentDraftDeletionRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentDraftDeletionService agentDraftDeletionService(AgentDirectoryService directories,
            AgentDirectoryRepository rows, AgentDraftDeletionRepository drafts, AgentPublicationSelectionPort selections,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids, Clock clock) {
        return new AgentDraftDeletionService(directories, rows, drafts, selections, transactions, ids, clock);
    }
}
