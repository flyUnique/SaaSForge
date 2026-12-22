package io.saasforge.app.agent.file;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPersistenceAutoConfiguration.class, FileRuntimeAutoConfiguration.class, MetadataReleasePersistenceAutoConfiguration.class},
        before = AgentReleaseInstallationAutoConfiguration.class,
        afterName = "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration")
@ConditionalOnBean({AgentDefinitionRepository.class, AgentReleaseRepository.class, AgentPublicationSelectionPort.class,
        InstallationMaterialRepository.class, ReleaseAttachmentRepository.class,
        FileApplicationService.class, MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class})
public class AgentReleaseAvatarPublicationConfiguration {
    @Bean @ConditionalOnMissingBean(AgentReleasePublicationFilePort.class)
    AgentReleaseAvatarPublicationAdapter agentReleaseAvatarPublicationAdapter(AgentDefinitionRepository definitions, AgentReleaseRepository releases,
            AgentPublicationSelectionPort selections, InstallationMaterialRepository materials,
            ReleaseAttachmentRepository transfers, FileApplicationService files, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, ObjectProvider<AgentReleaseInstallationService> service) {
        return new AgentReleaseAvatarPublicationAdapter(definitions, releases, selections, materials, transfers, files, authority, journal, service::getIfAvailable);
    }
}
