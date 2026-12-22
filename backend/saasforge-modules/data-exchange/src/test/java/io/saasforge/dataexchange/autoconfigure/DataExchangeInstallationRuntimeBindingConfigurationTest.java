package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class DataExchangeInstallationRuntimeBindingConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataExchangeInstallationRuntimeBindingAutoConfiguration.class))

            .withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
            .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
            .withBean(QueryVersionBindingRepository.class, () -> mock(QueryVersionBindingRepository.class));

    @Test
    void assemblesRuntimeBindingWithEveryMandatoryOwnedContractWithoutStartupIo() {
        runner.withBean(DataSourceConfigurationRevisionService.class, () -> mock(DataSourceConfigurationRevisionService.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationRuntimeBindingService.class);
            verifyNoInteractions(context.getBean(ExchangeInstallationCandidateRepository.class), context.getBean(ExchangeQueryRepository.class),
                    context.getBean(QueryVersionBindingRepository.class), context.getBean(DataSourceConfigurationRevisionService.class));
        });
    }

    @Test
    void missingConfigurationAuthorityDoesNotAdvertiseAnUnboundRuntime() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationRuntimeBindingService.class));
    }

    @Test
    void defaultExchangeRegistersRuntimeBindingWhenAuthorityExists() {
        runner.withBean(DataSourceConfigurationRevisionService.class, () -> mock(DataSourceConfigurationRevisionService.class))

                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationRuntimeBindingService.class));
    }
}
