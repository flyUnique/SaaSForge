package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataExchangeInstallationQueryReadConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataExchangeInstallationQueryReadAutoConfiguration.class))
            .withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
            .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
            .withBean(ExchangeInstallationValidationService.class, () -> mock(ExchangeInstallationValidationService.class))
            .withBean(ExchangeInstallationReuseService.class, () -> mock(ExchangeInstallationReuseService.class));

    @Test
    void requiresFreshOwnedAuthorityToAssembleTheNativeReader() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationQueryReadService.class));
    }

    @Test
    void missingOwnedAuthorityDoesNotCreateAnUnvalidatedReader() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationQueryReadService.class));
    }
}
