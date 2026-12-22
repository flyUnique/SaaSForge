package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort;
import io.saasforge.app.agent.file.AgentReleaseAvatarPublicationAdapter;
import io.saasforge.app.agent.file.AgentReleaseAvatarPublicationConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentReleaseAvatarPublicationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
            AgentReleaseInstallationAutoConfiguration.class, AgentReleaseAvatarPublicationConfiguration.class));
    @Test void incompleteNativeFileInfrastructureDoesNotCreateAPublicationPort() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleasePublicationFilePort.class)
                .doesNotHaveBean(AgentReleaseInstallationService.class));
    }
    @Test void exactNativeHistoryAndPublicationSelectionAreBothRequiredForAvatarAuthorization() {
        supplied().withBean(io.saasforge.agent.port.metadata.AgentReleaseRepository.class,
                        () -> mock(io.saasforge.agent.port.metadata.AgentReleaseRepository.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleasePublicationFilePort.class));
        supplied().withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class,
                        () -> mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleasePublicationFilePort.class));
    }
    @Test void genuineFileAdapterIsRegisteredBeforeTheOwningPublicationService() {
        supplied().withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(io.saasforge.agent.port.metadata.AgentReleaseRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentReleaseRepository.class))
                .withBean(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class))
                .withBean(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class))
                .withBean(io.saasforge.agent.core.definition.AgentReleaseValidator.class, () -> mock(io.saasforge.agent.core.definition.AgentReleaseValidator.class))
                .withBean(io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort.class))
                .withBean(io.saasforge.agent.port.metadata.AgentReleaseResourcePort.class, () -> mock(io.saasforge.agent.port.metadata.AgentReleaseResourcePort.class))

                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(org.springframework.transaction.support.TransactionOperations.class, () -> mock(org.springframework.transaction.support.TransactionOperations.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentReleasePublicationFilePort.class).hasSingleBean(AgentReleaseInstallationService.class);
                    assertThat(context.getBean(AgentReleasePublicationFilePort.class)).isInstanceOf(AgentReleaseAvatarPublicationAdapter.class);
                });
    }
    @Test void explicitlyProvidedNativeFilePortIsRespected() {
        var port = mock(AgentReleasePublicationFilePort.class);
        supplied().withBean(AgentReleasePublicationFilePort.class, () -> port).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleaseAvatarPublicationAdapter.class);
            assertThat(context.getBean(AgentReleasePublicationFilePort.class)).isSameAs(port);
        });
    }
    private ApplicationContextRunner supplied() {
        return runner.withBean(io.saasforge.agent.port.metadata.AgentDefinitionRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentDefinitionRepository.class))
                .withBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class, () -> mock(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class))
                .withBean(io.saasforge.metadatarelease.port.ReleaseAttachmentRepository.class, () -> mock(io.saasforge.metadatarelease.port.ReleaseAttachmentRepository.class))
                .withBean(io.saasforge.file.application.FileApplicationService.class, () -> mock(io.saasforge.file.application.FileApplicationService.class))
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.metadata.installation.NativeInstallationJournal.class, () -> mock(io.saasforge.metadata.installation.NativeInstallationJournal.class));
    }
}
