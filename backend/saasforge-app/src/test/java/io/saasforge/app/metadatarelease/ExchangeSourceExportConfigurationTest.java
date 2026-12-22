package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.file.ExchangeTemplateSourceFileProvider;
import io.saasforge.app.metadatarelease.config.ExchangeSourceExportConfiguration;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ExchangeSourceExportConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExchangeSourceExportConfiguration.class))
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
            .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class));

    @Test
    void requiresTheOwnedSourceServiceAndAssemblesAProviderWithoutAnyIo() {
        runner.withBean(ExchangeInstallationService.class, () -> mock(ExchangeInstallationService.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ExchangePortableArtifactExporter.class).hasSingleBean(ExchangeTemplateSourceFileProvider.class);
            verifyNoInteractions(context.getBean(ExchangeInstallationService.class), context.getBean(IamAuthenticationService.class));
        });
    }

    @Test
    void doesNotInventASourceProviderWithoutTheNativeOwnerService() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangePortableArtifactExporter.class)
                .doesNotHaveBean(ExchangeTemplateSourceFileProvider.class));
    }
}
