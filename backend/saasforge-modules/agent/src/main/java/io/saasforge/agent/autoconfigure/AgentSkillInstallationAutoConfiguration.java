package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseDependencyValidator;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPersistenceAutoConfiguration.class, AgentManagementAutoConfiguration.class},
        afterName = {"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration",
                "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration"})
@ConditionalOnBean({io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, AgentSkillDefinitionRepository.class, AgentCapabilityRepository.class,
        AgentSkillReleaseRepository.class, AgentSkillResourcePort.class, MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class, Clock.class})
public class AgentSkillInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AgentSkillInstallationService.class)
    AgentSkillInstallationService agentSkillInstallationService(AgentSkillDefinitionRepository definitions, AgentCapabilityRepository capabilities, AgentSkillReleaseRepository skills, AgentSkillResourcePort resources, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, Clock clock, io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections, ObjectProvider<CapabilityExecutor> executors) {
        return new AgentSkillInstallationService(definitions, skills,
                new AgentReleaseDependencyValidator(capabilities, skills, executors.orderedStream().toList()), resources, authority, journal, clock, selections);
    }
}
