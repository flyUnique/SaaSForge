package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.BiDashboardMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDatasetMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDimensionMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiChartMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDashboardRendererCatalogPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiChartInstallationService;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class BiMetadataContributorConfigurationTest {
    private final BiNativeApplicationService nativeService = mock(BiNativeApplicationService.class);
    private final BiMetadataReleaseService releases = mock(BiMetadataReleaseService.class);
    private final BiDimensionInstallationService dimensions = mock(BiDimensionInstallationService.class);
    private final BiChartInstallationService charts = mock(BiChartInstallationService.class);
    private final BiDashboardInstallationService dashboards = mock(BiDashboardInstallationService.class);
    private final ExchangePortableArtifactExporter exporter = mock(ExchangePortableArtifactExporter.class);

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(BiMetadataContributorConfiguration.class,
                        BiDimensionContributorConfiguration.class, BiChartContributorConfiguration.class, BiDashboardContributorConfiguration.class))

                .withBean(BiNativeApplicationService.class, () -> nativeService)
                .withBean(BiMetadataReleaseService.class, () -> releases)
                .withBean(BiDimensionInstallationService.class, () -> dimensions)
                .withBean(BiChartInstallationService.class, () -> charts)
                .withBean(BiDashboardInstallationService.class, () -> dashboards)
                .withBean(ExchangePortableArtifactExporter.class, () -> exporter)
                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
                .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
                .withBean(BiDashboardRepository.class, () -> mock(BiDashboardRepository.class))
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC);
    }

    @Test
    void fiveBiTypesRegisterBothSourceAndApplicationContractsWithoutReporting() {
        runner().withBean(BiDashboardRendererCatalogPort.class, () -> mock(BiDashboardRendererCatalogPort.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(MetadataContributor.class).values()).extracting(MetadataContributor::resourceType)
                    .containsExactlyInAnyOrder("BI_DATASET_VERSION", "BI_METRIC_VERSION", "BI_DIMENSION", "BI_CHART", "BI_DASHBOARD");
            assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values()).extracting(MetadataApplicationContributor::resourceType)
                    .containsExactlyInAnyOrder("BI_DATASET_VERSION", "BI_METRIC_VERSION", "BI_DIMENSION", "BI_CHART", "BI_DASHBOARD");
            verifyNoInteractions(nativeService, releases, dimensions, charts, dashboards, exporter);
        });
    }

    @Test
    void missingDashboardRendererKeepsOtherBiTypesAvailable() {
        runner().run(context -> assertThat(context).hasNotFailed().hasSingleBean(BiDatasetMetadataContributor.class)
                .hasSingleBean(BiDimensionMetadataContributor.class).hasSingleBean(BiChartMetadataContributor.class)
                .doesNotHaveBean(BiDashboardMetadataContributor.class));
    }

    @Test
    void missingNativePortsDoesNotRegisterUnusableContributors() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(BiMetadataContributorConfiguration.class,
                        BiDimensionContributorConfiguration.class, BiChartContributorConfiguration.class, BiDashboardContributorConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MetadataContributor.class)
                        .doesNotHaveBean(MetadataApplicationContributor.class));
    }
}
