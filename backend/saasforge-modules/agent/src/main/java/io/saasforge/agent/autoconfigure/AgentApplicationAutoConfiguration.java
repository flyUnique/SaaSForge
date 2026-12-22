package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        AgentFoundationAutoConfiguration.class,
        AgentPayloadAutoConfiguration.class,
        AgentPersistenceAutoConfiguration.class,
        AgentRunDispatchAutoConfiguration.class
})
@ConditionalOnBean({
        AgentThreadRepository.class,
        AgentMessageRepository.class,
        AgentRunRepository.class,
        AgentPayloadCodec.class,
        PlatformTransactionManager.class
})
public class AgentApplicationAutoConfiguration {

    @Bean("agentTransactionOperations")
    @ConditionalOnMissingBean(name = "agentTransactionOperations")
    public TransactionOperations agentTransactionOperations(
            PlatformTransactionManager transactionManager
    ) {
        return new TransactionTemplate(transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentRunDispatchPort.class, AgentSessionLeaseRepository.class, AgentSkillReleaseRepository.class})
    public AgentRunSubmissionService agentRunSubmissionService(
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentRunRepository runs,
            AgentPayloadCodec payloadPayloadCodec,
            AgentRunDispatchPort dispatcher,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            AgentSessionLeaseRepository leases,
            AgentSkillReleaseRepository skills
    ) {
        return new AgentRunSubmissionService(
                threads,
                messages,
                runs,
                payloadPayloadCodec,
                dispatcher,
                transactions,
                idSupplier,
                clock,
                leases,
                skills);
    }

}
