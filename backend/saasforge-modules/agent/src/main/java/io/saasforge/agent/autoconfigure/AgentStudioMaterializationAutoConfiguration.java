package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.application.studio.AgentDraftService;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;

@AutoConfiguration(after = {AgentManagementAutoConfiguration.class})
public class AgentStudioMaterializationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(value = {AgentDraftRepository.class, AgentDraftService.class, AgentDefinitionRepository.class, AgentReleaseRepository.class, AgentDefinitionService.class, Clock.class}, name = "agentTransactionOperations")
    public AgentDraftMaterializationService agentDraftMaterializationService(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            AgentReleaseRepository releases,
            AgentDefinitionService definitionService,
            ObjectProvider<AgentStudioResourceValidationPort> resources,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            Clock clock) {
        return new AgentDraftMaterializationService(
                definitions,
                drafts,
                releases,
                definitionService,
                resources.getIfAvailable(AgentStudioResourceValidationPort::unavailable),
                transactions,
                clock);
    }
}
