package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class DataExchangeInstallationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataExchangeReleaseAutoConfiguration.class))

            .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
            .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
            .withBean(ExchangeTemplateRepository.class, () -> mock(ExchangeTemplateRepository.class))
            .withBean(ExchangeFilePort.class, () -> mock(ExchangeFilePort.class))
            .withBean(ImportHandlerRegistry.class, () -> new ImportHandlerRegistry(java.util.List.of()));

    @Test
    void assemblesOwnedSourceServicesWithTheSingleSharedAuthority() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationService.class);
            verifyNoInteractions(context.getBean(MetadataOwnerAuthorizationPort.class), context.getBean(ExchangeDataSourceRepository.class),
                    context.getBean(ExchangeQueryRepository.class), context.getBean(ExchangeTemplateRepository.class));
        });
    }

    @Test
    void doesNotAssembleAnUnrestrictedSourceServiceWithoutOwnerAuthority() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationService.class));
    }
}
