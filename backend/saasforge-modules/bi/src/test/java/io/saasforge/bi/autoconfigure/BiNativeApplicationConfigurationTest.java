package io.saasforge.bi.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class BiNativeApplicationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BiApplicationAutoConfiguration.class))
            .withBean(BiDashboardRepository.class, () -> mock(BiDashboardRepository.class))
            .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
            .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
            .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

    @Test
    void assemblesNativePublicationOnlyWithQueryValidationPort() {
        runner.run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(BiNativeApplicationService.class));
        runner.withBean(BiDatasetQueryPort.class, () -> mock(BiDatasetQueryPort.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(BiNativeApplicationService.class));
        runner.withBean(BiNativePublicationRepository.class, () -> mock(BiNativePublicationRepository.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(BiNativeApplicationService.class));
        runner.withBean(BiDatasetQueryPort.class, () -> mock(BiDatasetQueryPort.class))
                .withBean(BiNativePublicationRepository.class, () -> mock(BiNativePublicationRepository.class))
                .run(c -> assertThat(c).hasNotFailed().hasSingleBean(BiNativeApplicationService.class));
    }
    @Test
    void ownsAllThreeInstallationServicesAndSharesActualNativeValidators() {
        runner.withBean(BiDatasetQueryPort.class, () -> mock(BiDatasetQueryPort.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(io.saasforge.bi.application.release.BiDimensionInstallationService.class);
            assertThat(context).doesNotHaveBean(io.saasforge.bi.application.release.BiChartInstallationService.class);
            assertThat(context).doesNotHaveBean(io.saasforge.bi.application.release.BiDashboardInstallationService.class);
        });
        runner.withBean(BiNativePublicationRepository.class, () -> mock(BiNativePublicationRepository.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(io.saasforge.bi.application.release.BiDimensionInstallationService.class);
            assertThat(context).hasSingleBean(io.saasforge.bi.application.release.BiChartInstallationService.class);
            assertThat(context).hasSingleBean(io.saasforge.bi.application.release.BiDashboardInstallationService.class);
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(
                    io.saasforge.bi.application.release.BiDimensionInstallationService.class), "validator"))
                    .isSameAs(context.getBean(io.saasforge.bi.application.semantic.BiSemanticValidator.class));
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(
                    io.saasforge.bi.application.release.BiChartInstallationService.class), "validator"))
                    .isSameAs(context.getBean(io.saasforge.bi.application.chart.BiChartValidator.class));
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(
                    io.saasforge.bi.application.release.BiDashboardInstallationService.class), "validator"))
                    .isSameAs(context.getBean(io.saasforge.bi.application.dashboard.BiDashboardValidator.class));
        });
    }

}
