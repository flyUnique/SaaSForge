package io.saasforge.app.metadatapublication.config;

import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.app.metadatachange.adapter.ai.AiPromptMetadataVersionProvider;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IntelligencePublicationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IntelligencePublicationConfiguration.class));

    @Test void disabledOwnersDoNotRegisterPublicationClaims() {
        runner.run(context -> assertThat(context.getBeansOfType(MetadataPublicationProvider.class)).isEmpty());
    }

    @Test void allSevenNativeOwnersRegisterExactlyOnce() {
        runner.withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentCapabilityPublicationService.class, () -> mock(AgentCapabilityPublicationService.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentDefinitionService.class, () -> mock(AgentDefinitionService.class))
                .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                .withBean(AgentSkillService.class, () -> mock(AgentSkillService.class))
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptMetadataVersionProvider.class, () -> mock(AiPromptMetadataVersionProvider.class))
                .withBean(AiUseCaseManagementApplicationService.class, () -> mock(AiUseCaseManagementApplicationService.class))
                .withBean(SandboxConfigurationRepository.class, () -> mock(SandboxConfigurationRepository.class))
                .withBean(SandboxConfigurationService.class, () -> mock(SandboxConfigurationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(MetadataPublicationProvider.class).values())
                            .extracting(MetadataPublicationProvider::resourceType).containsExactlyInAnyOrder("AI_PROMPT",
                                    "AGENT_RELEASE", "AGENT_SKILL_RELEASE", "AGENT_CAPABILITY", "SANDBOX_TEMPLATE",
                                    "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE");
                });
    }
}
