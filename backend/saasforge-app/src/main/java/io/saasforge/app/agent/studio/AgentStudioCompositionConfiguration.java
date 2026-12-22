package io.saasforge.app.agent.studio;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.autoconfigure.AgentManagementAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.ai.autoconfigure.AiSynchronousRuntimeAutoConfiguration;
import io.saasforge.security.AuthorizationPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        AgentManagementAutoConfiguration.class,
        AiSynchronousRuntimeAutoConfiguration.class
}, afterName = {"io.saasforge.agent.autoconfigure.AgentStudioMaterializationAutoConfiguration"})
public class AgentStudioCompositionConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(AgentDefinitionRepository.class)
    public AgentStudioResourceCatalogService agentStudioResourceCatalogService(
            AgentDefinitionRepository definitions,
            ObjectProvider<AgentModelProfileCatalogQueryService> models,
            ObjectProvider<AgentCapabilityCatalogQueryService> capabilities,
            ObjectProvider<AgentSkillService> skills,
            AuthorizationPort authorization
    ) {
        return new AgentStudioResourceCatalogService(definitions, models, capabilities, skills, authorization);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(SynchronousStructuredAiService.class)
    public AgentPromptOptimizationService agentPromptOptimizationService(
            SynchronousStructuredAiService ai,
            ObjectMapper json
    ) {
        return new AgentPromptOptimizationService(ai, json);
    }

}
