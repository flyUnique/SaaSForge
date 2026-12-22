package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor;
import io.saasforge.app.metadatarelease.config.AgentCapabilitySourceConfiguration;
import io.saasforge.app.metadatarelease.config.AgentCapabilityContributorConfiguration;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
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

class AgentCapabilityContributorConfigurationTest {
    private ApplicationContextRunner runner() throws Exception {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AgentCapabilitySourceConfiguration.class, AgentCapabilityContributorConfiguration.class));
    }
    @Test void absentOwningServiceDoesNotAdvertiseTheCapabilityType() throws Exception {
        runner().run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentCapabilityPortableArtifactExporter.class)
                .doesNotHaveBean(AgentCapabilityMetadataContributor.class));
    }
    @Test void sourceAndBothApplicationProtocolsAssembleFromNativeAndBindingDependencies() throws Exception {
        runner().withBean(AgentCapabilityInstallationService.class, () -> mock(AgentCapabilityInstallationService.class))
                .withBean(AgentCapabilityDeploymentPort.class, () -> mock(AgentCapabilityDeploymentPort.class))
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
                    assertThat(context).hasNotFailed().hasSingleBean(AgentCapabilityPortableArtifactExporter.class).hasSingleBean(AgentCapabilityMetadataContributor.class);
                    var contributor = context.getBean(AgentCapabilityMetadataContributor.class);
                    assertThat(context.getBeansOfType(MetadataContributor.class).values()).containsExactly(contributor);
                    assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values()).containsExactly(contributor);
                });
    }
}
