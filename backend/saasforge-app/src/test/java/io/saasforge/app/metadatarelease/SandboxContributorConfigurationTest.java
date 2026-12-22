package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.SandboxMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.SandboxPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.SandboxRouteBindingResolver;
import io.saasforge.app.metadatarelease.config.SandboxSourceConfiguration;
import io.saasforge.app.metadatarelease.config.SandboxBindingConfiguration;
import io.saasforge.app.metadatarelease.config.SandboxContributorConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SandboxContributorConfigurationTest {
    @Test void nativeInstallationAutoConfigurationIsDiscoverableFromTheRuntimeModule() {
        assertThat(org.springframework.boot.context.annotation.ImportCandidates.load(
                org.springframework.boot.autoconfigure.AutoConfiguration.class, getClass().getClassLoader()))
                .contains(io.saasforge.sandbox.autoconfigure.SandboxConfigurationInstallationAutoConfiguration.class.getName());
    }
    @Test void orderedIndependentConfigurationRegistersBothProtocolsForAllThreeNativeTypes() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                SandboxContributorConfiguration.class, SandboxBindingConfiguration.class, SandboxSourceConfiguration.class))
                .withBean(SandboxConfigurationInstallationService.class, () -> mock(SandboxConfigurationInstallationService.class))
                .withBean(SandboxConfigurationService.class, () -> mock(SandboxConfigurationService.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(SandboxConfigurationRepository.class, () -> mock(SandboxConfigurationRepository.class))
                .withBean(SandboxProviderRegistry.class, () -> mock(SandboxProviderRegistry.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new).withBean(Clock.class, Clock::systemUTC);
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(SandboxPortableArtifactExporter.class)
                .hasSingleBean(SandboxRouteBindingResolver.class).doesNotHaveBean(SandboxMetadataContributor.class));
        runner.withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class)).run(context -> {
            assertThat(context).hasNotFailed();
            var source = context.getBeansOfType(MetadataContributor.class).values();
            assertThat(source).extracting(MetadataContributor::resourceType).containsExactlyInAnyOrder("SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE");
            assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values()).containsExactlyInAnyOrderElementsOf(source.stream().map(MetadataApplicationContributor.class::cast).toList());
        });
    }
    @Test void missingNativeServiceDoesNotAdvertiseAnySandboxProtocol() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SandboxContributorConfiguration.class,
                SandboxBindingConfiguration.class, SandboxSourceConfiguration.class)).run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(SandboxMetadataContributor.class).doesNotHaveBean(SandboxPortableArtifactExporter.class));
    }
}
