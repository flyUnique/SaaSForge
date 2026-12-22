package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class DataExchangeInstallationReuseConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataExchangeInstallationReuseAutoConfiguration.class))

            .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
            .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
            .withBean(ExchangeTemplateRepository.class, () -> mock(ExchangeTemplateRepository.class))
            .withBean(ExchangeInstallationService.class, () -> mock(ExchangeInstallationService.class))
            .withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
            .withBean(ExchangeInstallationValidationService.class, () -> mock(ExchangeInstallationValidationService.class))
            .withBean(DataSourceConfigurationRevisionService.class, () -> mock(DataSourceConfigurationRevisionService.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

    @Test
    void assemblesExactNativeReuseWithoutIoOrNativeMutation() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationReuseService.class);
            verifyNoInteractions(context.getBean(ExchangeInstallationCandidateRepository.class));
        });
    }

    @Test
    void refusesAssemblyWithoutTrustedOwnerAuthority() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationReuseService.class));
    }
}
