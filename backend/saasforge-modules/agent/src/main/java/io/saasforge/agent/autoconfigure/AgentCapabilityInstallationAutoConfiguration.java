package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPersistenceAutoConfiguration.class, AgentManagementAutoConfiguration.class},
        afterName = {"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration",
                "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration"})
@ConditionalOnBean({io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, AgentCapabilityRepository.class, AgentCapabilityDeploymentPort.class, MetadataOwnerAuthorizationPort.class,
        NativeInstallationJournal.class, Clock.class})
public class AgentCapabilityInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AgentCapabilityInstallationService.class)
    AgentCapabilityInstallationService agentCapabilityInstallationService(AgentCapabilityRepository repository, AgentCapabilityDeploymentPort deployment,
            MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, Clock clock, io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections) {
        return new AgentCapabilityInstallationService(repository, deployment, authority, journal, clock, selections);
    }
}
