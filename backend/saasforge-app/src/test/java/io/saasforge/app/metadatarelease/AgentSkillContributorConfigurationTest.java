package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentSkillMetadataContributor;
import io.saasforge.app.metadatarelease.config.AgentSkillSourceConfiguration;
import io.saasforge.app.metadatarelease.config.AgentSkillContributorConfiguration;
import io.saasforge.app.metadatarelease.adapter.binding.ExecutorBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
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

class AgentSkillContributorConfigurationTest {
    private ApplicationContextRunner runner() throws Exception {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AgentSkillSourceConfiguration.class, AgentSkillContributorConfiguration.class));
    }
    @Test void absentOwningServiceDoesNotAdvertiseTheSkillType() throws Exception {
        runner().run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentSkillPortableArtifactExporter.class).doesNotHaveBean(AgentSkillMetadataContributor.class));
    }
    @Test void sourceAndBothApplicationProtocolsAssembleFromNativeAndBindingDependencies() throws Exception {
        var type = AgentSkillMetadataContributor.class;
        runner().withBean(AgentCapabilityInstallationService.class, () -> mock(AgentCapabilityInstallationService.class))
                .withBean(io.saasforge.agent.application.skill.AgentSkillInstallationService.class, () -> mock(io.saasforge.agent.application.skill.AgentSkillInstallationService.class))
                .withBean(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentSkillReleaseRepository.class))
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter.class, () -> mock(io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentMcpConnectionRepository.class, () -> mock(AgentMcpConnectionRepository.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamPermissionBindingCatalog.class, () -> mock(IamPermissionBindingCatalog.class))
                .withBean(TenantBindingResolver.class, () -> {
                    var tenants = mock(TenantBindingResolver.class);
                    org.mockito.Mockito.when(tenants.kind()).thenReturn(io.saasforge.metadatarelease.core.model.BindingValue.Kind.TENANT);
                    return tenants;
                })
                .withBean(PermissionBindingResolver.class, () -> new PermissionBindingResolver(mock(IamPermissionBindingCatalog.class)))
                .withBean(ExecutorBindingResolver.class, () -> new ExecutorBindingResolver(java.util.List.of()))
                .withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new).withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentSkillPortableArtifactExporter.class).hasSingleBean(type);
                    var contributor = context.getBean(type);
                    assertThat(context.getBeansOfType(MetadataContributor.class).values()).containsExactly((MetadataContributor) contributor);
                    assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values()).containsExactly((MetadataApplicationContributor) contributor);
                });
    }
}
