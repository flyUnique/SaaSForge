package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseDependencyValidator;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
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
@ConditionalOnBean({io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, AgentDefinitionRepository.class, AgentReleaseRepository.class, AgentCapabilityRepository.class,
        AgentSkillReleaseRepository.class, AgentReleaseValidator.class, AgentModelProfileCompatibilityPort.class,
        AgentReleaseResourcePort.class, io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.class, MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class, Clock.class})
public class AgentReleaseInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AgentReleaseInstallationService.class)
    AgentReleaseInstallationService agentReleaseInstallationService(AgentDefinitionRepository definitions, AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities, AgentSkillReleaseRepository skills, AgentReleaseValidator validator,
            AgentModelProfileCompatibilityPort models, AgentReleaseResourcePort resources, io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort publicationFiles, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, Clock clock, io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections, ObjectProvider<CapabilityExecutor> executors) {
        return new AgentReleaseInstallationService(definitions, releases, validator,
                new AgentReleaseDependencyValidator(capabilities, skills, executors.orderedStream().toList()), models, resources, publicationFiles, authority, journal, clock, selections);
    }
}
