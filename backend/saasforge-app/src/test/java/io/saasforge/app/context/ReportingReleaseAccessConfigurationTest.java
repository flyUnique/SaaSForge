package io.saasforge.app.context;

import io.saasforge.app.metadatarelease.adapter.ReportingReleaseAccessAdapter;
import io.saasforge.app.metadatarelease.config.ReportingReleaseAccessConfiguration;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingReleaseAccessConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReportingReleaseAccessConfiguration.class))

            .withBean(ReleaseInstallationRepository.class,
                    () -> mock(ReleaseInstallationRepository.class))
            .withBean(EnvironmentBindingRepository.class,
                    () -> mock(EnvironmentBindingRepository.class))
            .withBean(ExchangeQueryRepository.class,
                    () -> mock(ExchangeQueryRepository.class))
            .withBean(ExchangeDataSourceRepository.class,
                    () -> mock(ExchangeDataSourceRepository.class))
            .withBean(ExchangeInstallationRuntimeBindingService.class,
                    () -> mock(ExchangeInstallationRuntimeBindingService.class))
            .withBean(BiDatasetRepository.class,
                    () -> mock(BiDatasetRepository.class))
            .withBean(BiSemanticRepository.class,
                    () -> mock(BiSemanticRepository.class))
            .withBean(ReportVersionRepository.class,
                    () -> mock(ReportVersionRepository.class));

    @Test
    void registersReleaseAccessBeforeReportingApplicationServices() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ReleaseAdmissionService.class);
            assertThat(context).hasSingleBean(ReportingReleaseAccessAdapter.class);
            assertThat(context).hasSingleBean(ReportReleaseAccessPort.class);
        });
    }

    @Test
    void backsOffWhenARequiredRepositoryIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ReportingReleaseAccessConfiguration.class))

                .withBean(ReleaseInstallationRepository.class,
                        () -> mock(ReleaseInstallationRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ReleaseAdmissionService.class);
                    assertThat(context).doesNotHaveBean(ReportReleaseAccessPort.class);
                });
    }
}
