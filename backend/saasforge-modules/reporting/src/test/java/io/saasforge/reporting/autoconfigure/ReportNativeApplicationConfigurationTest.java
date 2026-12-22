package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportNativePublicationRepository;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportNativeApplicationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReportingFoundationAutoConfiguration.class, ReportingApplicationAutoConfiguration.class))

            .withBean(ReportDefinitionRepository.class, () -> mock(ReportDefinitionRepository.class))
            .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
            .withBean(ReportVersionDependencyRepository.class, () -> mock(ReportVersionDependencyRepository.class))
            .withBean(ReportBiReadPort.class, () -> mock(ReportBiReadPort.class))
            .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
            .withBean(io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper.class,
                    () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper.class))
            .withBean(io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper.class,
                    () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper.class));

    @Test
    void authorActivationRequiresTheNativePublicationSelectionRepository() {
        runner.run(c -> assertThat(c).hasNotFailed()
                .doesNotHaveBean(io.saasforge.reporting.application.definition.ReportDefinitionApplicationService.class));
        runner.withBean(ReportNativePublicationRepository.class, () -> mock(ReportNativePublicationRepository.class))
                .run(c -> assertThat(c).hasNotFailed()
                        .hasSingleBean(io.saasforge.reporting.application.definition.ReportDefinitionApplicationService.class));
    }

    @Test
    void nativePublicationRequiresInstalledAccessAndUsesModuleServices() {
        runner.run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(ReportNativeApplicationService.class));
        runner.withBean(ReportReleaseAccessPort.class, () -> mock(ReportReleaseAccessPort.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(ReportNativeApplicationService.class));
        runner.withBean(ReportNativePublicationRepository.class, () -> mock(ReportNativePublicationRepository.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(ReportNativeApplicationService.class));
        runner.withBean(ReportReleaseAccessPort.class, () -> mock(ReportReleaseAccessPort.class))
                .withBean(ReportNativePublicationRepository.class, () -> mock(ReportNativePublicationRepository.class))
                .run(c -> assertThat(c).hasNotFailed().hasSingleBean(ReportNativeApplicationService.class));
    }
}
