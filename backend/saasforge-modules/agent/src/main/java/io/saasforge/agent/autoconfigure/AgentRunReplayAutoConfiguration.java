package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.AgentRunReplayService;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        AgentApplicationAutoConfiguration.class,
        AgentPersistenceAutoConfiguration.class,
        AgentRuntimeQueryAutoConfiguration.class
})
@ConditionalOnBean({
        AgentRuntimeQueryService.class,
        AgentThreadService.class,
        AgentRunSubmissionService.class,
        AgentRunReplayRepository.class
})
public class AgentRunReplayAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    AgentRunReplayService agentRunReplayService(
            AgentRuntimeQueryService queries,
            AgentThreadService threads,
            AgentRunSubmissionService submissions,
            AgentRunReplayRepository replays,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock
    ) {
        return new AgentRunReplayService(queries, threads, submissions, replays, transactions, idSupplier, clock);
    }
}
