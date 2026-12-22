package io.saasforge.app.metadatapublication.config;

import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.autoconfigure.AgentCapabilityPublicationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentManagementAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentSkillAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.app.metadatachange.adapter.ai.AiPromptMetadataVersionProvider;
import io.saasforge.app.metadatachange.config.AiPromptMetadataVersionConfiguration;
import io.saasforge.app.metadatapublication.adapter.intelligence.AgentCapabilityPublicationProvider;
import io.saasforge.app.metadatapublication.adapter.intelligence.AgentReleasePublicationProvider;
import io.saasforge.app.metadatapublication.adapter.intelligence.AgentSkillPublicationProvider;
import io.saasforge.app.metadatapublication.adapter.intelligence.AiPromptPublicationProvider;
import io.saasforge.app.metadatapublication.adapter.intelligence.SandboxPublicationProvider;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.autoconfigure.SandboxRuntimeAutoConfiguration;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentCapabilityPublicationAutoConfiguration.class, AgentManagementAutoConfiguration.class,
        AgentSkillAutoConfiguration.class, AiPromptMetadataVersionConfiguration.class, SandboxRuntimeAutoConfiguration.class})
public class IntelligencePublicationConfiguration {
    @Bean
    @ConditionalOnBean({AiUseCaseRepository.class, AiPromptMetadataVersionProvider.class, AiUseCaseManagementApplicationService.class})
    @ConditionalOnMissingBean(AiPromptPublicationProvider.class)
    AiPromptPublicationProvider aiPromptPublicationProvider(AiUseCaseRepository repository,
            AiPromptMetadataVersionProvider history, AiUseCaseManagementApplicationService service) {
        return new AiPromptPublicationProvider(repository, history, service);
    }

    @Bean
    @ConditionalOnBean({AgentReleaseRepository.class, AgentDefinitionService.class})
    @ConditionalOnMissingBean(AgentReleasePublicationProvider.class)
    AgentReleasePublicationProvider agentReleasePublicationProvider(AgentReleaseRepository repository, AgentDefinitionService service) {
        return new AgentReleasePublicationProvider(repository, service);
    }

    @Bean
    @ConditionalOnBean({AgentSkillReleaseRepository.class, AgentSkillService.class})
    @ConditionalOnMissingBean(AgentSkillPublicationProvider.class)
    AgentSkillPublicationProvider agentSkillPublicationProvider(AgentSkillReleaseRepository repository, AgentSkillService service) {
        return new AgentSkillPublicationProvider(repository, service);
    }

    @Bean
    @ConditionalOnBean({AgentCapabilityRepository.class, AgentCapabilityPublicationService.class})
    @ConditionalOnMissingBean(AgentCapabilityPublicationProvider.class)
    AgentCapabilityPublicationProvider agentCapabilityPublicationProvider(AgentCapabilityRepository repository, AgentCapabilityPublicationService service) {
        return new AgentCapabilityPublicationProvider(repository, service);
    }

    @Bean
    @ConditionalOnBean({SandboxConfigurationRepository.class, SandboxConfigurationService.class})
    @ConditionalOnMissingBean(name = "sandboxTemplatePublicationProvider")
    SandboxPublicationProvider sandboxTemplatePublicationProvider(SandboxConfigurationRepository repository, SandboxConfigurationService service) {
        return new SandboxPublicationProvider("SANDBOX_TEMPLATE", repository, service);
    }

    @Bean
    @ConditionalOnBean({SandboxConfigurationRepository.class, SandboxConfigurationService.class})
    @ConditionalOnMissingBean(name = "sandboxProfilePublicationProvider")
    SandboxPublicationProvider sandboxProfilePublicationProvider(SandboxConfigurationRepository repository, SandboxConfigurationService service) {
        return new SandboxPublicationProvider("SANDBOX_PROFILE", repository, service);
    }

    @Bean
    @ConditionalOnBean({SandboxConfigurationRepository.class, SandboxConfigurationService.class})
    @ConditionalOnMissingBean(name = "sandboxProviderRoutePublicationProvider")
    SandboxPublicationProvider sandboxProviderRoutePublicationProvider(SandboxConfigurationRepository repository, SandboxConfigurationService service) {
        return new SandboxPublicationProvider("SANDBOX_PROVIDER_ROUTE", repository, service);
    }
}
