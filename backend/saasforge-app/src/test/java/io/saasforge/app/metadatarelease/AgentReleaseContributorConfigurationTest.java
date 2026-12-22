package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentReleaseContributorConfigurationTest {
    private ApplicationContextRunner runner() throws Exception {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                Class.forName("io.saasforge.app.metadatarelease.config.AgentReleaseSourceConfiguration"),
                Class.forName("io.saasforge.app.metadatarelease.config.AgentReleaseContributorConfiguration")));
    }
    @Test void absentActualSourceDoesNotAdvertiseRelease() throws Exception {
        runner().run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleaseMetadataContributor.class));
    }
    @Test void actualSourceRequiresAuthorizedAvatarPortEvenWhenOtherDependenciesExist() throws Exception {
        var base = runner().withBean(AgentReleaseInstallationService.class, () -> mock(AgentReleaseInstallationService.class))
                .withBean(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class))
                .withBean(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class))
                .withBean(io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter.class, () -> mock(io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter.class))
                .withBean(io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter.class, () -> mock(io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter.class))
                .withBean(io.saasforge.iam.application.IamAuthenticationService.class, () -> mock(io.saasforge.iam.application.IamAuthenticationService.class))
                .withBean(io.saasforge.ai.port.AiModelProfileRegistry.class, () -> mock(io.saasforge.ai.port.AiModelProfileRegistry.class))
                .withBean(io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new);
        base.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleasePortableArtifactExporter.class));
        base.withBean(io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort.class, () -> mock(io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentReleasePortableArtifactExporter.class));
    }
    @Test void registersBothProtocolsOnlyWithOwningServicesAndActualSource() throws Exception {
        runner().withBean(AgentReleaseInstallationService.class, () -> mock(AgentReleaseInstallationService.class))
                .withBean(AgentCapabilityInstallationService.class, () -> mock(AgentCapabilityInstallationService.class))
                .withBean(AgentSkillInstallationService.class, () -> mock(AgentSkillInstallationService.class))
                .withBean(AgentReleasePortableArtifactExporter.class, () -> mock(AgentReleasePortableArtifactExporter.class))
                .withBean(TenantBindingResolver.class, () -> { var resolver = mock(TenantBindingResolver.class);
                    org.mockito.Mockito.when(resolver.kind()).thenReturn(io.saasforge.metadatarelease.core.model.BindingValue.Kind.TENANT); return resolver; })
                .withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new).withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentReleaseMetadataContributor.class);
                    var contributor = context.getBean(AgentReleaseMetadataContributor.class);
                    assertThat(context.getBeansOfType(MetadataContributor.class).values()).containsExactly((MetadataContributor) contributor);
                    assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values()).containsExactly((MetadataApplicationContributor) contributor);
                });
    }
}
