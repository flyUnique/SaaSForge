package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.application.security.AgentManagementAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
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
@ConditionalOnBean({io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class,
        AgentSkillDefinitionRepository.class,
        AgentSkillLifecycleRepository.class,
        AgentSkillReleaseRepository.class,
        AgentCapabilityRepository.class,
        TransactionOperations.class,
        Clock.class
})
public class AgentSkillAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentSkillService agentSkillService(
            AgentSkillDefinitionRepository definitions,
            AgentSkillReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections,
            ObjectProvider<CapabilityExecutor> executors,
            AgentManagementAccess access,
            AgentSkillLifecycleRepository lifecycle,
            AgentSkillImpactService impacts) {
        return new AgentSkillService(definitions, releases, capabilities, transactions, idSupplier, clock, selections,
                executors.orderedStream().toList(), access, lifecycle, impacts);
    }
}
