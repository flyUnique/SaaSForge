package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.app.metadatarelease.adapter.AgentPolicyMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.app.metadatarelease.config.AgentPolicySourceConfiguration;
import io.saasforge.app.metadatarelease.config.AgentReleaseBindingConfiguration;
import io.saasforge.app.metadatarelease.config.AgentCapabilityBindingConfiguration;
import io.saasforge.app.metadatarelease.config.AgentPolicyContributorConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentPolicyContributorConfigurationTest {
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentPolicyContributorConfiguration.class,
                AgentCapabilityBindingConfiguration.class, AgentReleaseBindingConfiguration.class, AgentPolicySourceConfiguration.class))
                .withBean(AgentPolicyInstallationService.class, () -> mock(AgentPolicyInstallationService.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(AgentDefinitionRepository.class, () -> mock(AgentDefinitionRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(TenantBindingResolver.class, () -> mock(TenantBindingResolver.class))
                .withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new).withBean(Clock.class, Clock::systemUTC);
    }
    @Test void nativeDeploymentAndDistinctBindingsAreRequiredBeforeAdvertisingBothProtocols() {
        runner().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AgentPolicyPortableArtifactExporter.class)
                    .doesNotHaveBean(AgentPolicyMetadataContributor.class);
            assertThat(context.getBeansOfType(AgentNativeVersionBindingResolver.class).values()).extracting(AgentNativeVersionBindingResolver::kind)
                    .containsExactly(BindingValue.Kind.AGENT_RELEASE);
        });
        runner().withBean(AgentCapabilityDeploymentPort.class, () -> mock(AgentCapabilityDeploymentPort.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AgentPolicyMetadataContributor.class);
            var contributor = context.getBean(AgentPolicyMetadataContributor.class);
            assertThat(context.getBeansOfType(MetadataContributor.class).values()).containsExactly(contributor);
            assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values()).containsExactly(contributor);
            assertThat(context.getBeansOfType(AgentNativeVersionBindingResolver.class).values()).extracting(AgentNativeVersionBindingResolver::kind)
                    .containsExactlyInAnyOrder(BindingValue.Kind.AGENT_RELEASE, BindingValue.Kind.AGENT_CAPABILITY);
        });
    }
    @Test void absentNativeDependenciesRegisterNoPolicySourceContributorOrTargetBindings() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentPolicyContributorConfiguration.class,
                AgentCapabilityBindingConfiguration.class, AgentReleaseBindingConfiguration.class, AgentPolicySourceConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentPolicyMetadataContributor.class)
                        .doesNotHaveBean(AgentPolicyPortableArtifactExporter.class).doesNotHaveBean(AgentNativeVersionBindingResolver.class));
    }
}
