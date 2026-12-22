package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.application.studio.AgentStudioPublishService;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

@AutoConfiguration(after = {AgentManagementAutoConfiguration.class, AgentStudioMaterializationAutoConfiguration.class}, afterName = {"io.saasforge.agent.autoconfigure.AgentStudioMaterializationAutoConfiguration"})
public class AgentStudioPublicationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(value = {AgentDraftMaterializationService.class, AgentDefinitionService.class, AgentReleaseRepository.class, AgentAliasRepository.class}, name = "agentTransactionOperations")
    public AgentStudioPublishService agentStudioPublishService(
            AgentDraftMaterializationService materialization,
            AgentDefinitionService definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions) {
        return new AgentStudioPublishService(
                materialization, definitions, releases, aliases, transactions);
    }
}
