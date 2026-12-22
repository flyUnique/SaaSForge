package io.saasforge.app.metadatapublication.config;

import io.saasforge.app.metadatachange.adapter.bi.BiDatasetMetadataVersionProvider;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataMetadataPublicationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataMetadataPublicationConfiguration.class));

    @Test
    void absentNativeCapabilitiesDoNotRegisterPublishers() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(MetadataPublicationProvider.class)).isEmpty();
        });
    }

    @Test
    void datasetPublicationDoesNotRequireReportingOrExchangeServices() {
        runner.withBean(BiDatasetMetadataVersionProvider.class, () -> mock(BiDatasetMetadataVersionProvider.class))
                .withBean(BiDatasetApplicationService.class, () -> mock(BiDatasetApplicationService.class))
                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(MetadataPublicationProvider.class).values())
                            .extracting(MetadataPublicationProvider::resourceType).containsExactly("BI_DATASET");
                });
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test
    void registersAllNineDataMetadataKindsWhenTheirNativeCapabilitiesExist() throws Exception {
        var configured = runner;
        for (String name : List.of(
                "app.metadatachange.adapter.ReportMetadataVersionProvider",
                "app.metadatachange.adapter.bi.BiDatasetMetadataVersionProvider",
                "app.metadatachange.adapter.bi.BiDimensionMetadataVersionProvider",
                "app.metadatachange.adapter.bi.BiMetricMetadataVersionProvider",
                "app.metadatachange.adapter.bi.BiChartMetadataVersionProvider",
                "app.metadatachange.adapter.bi.BiDashboardMetadataVersionProvider",
                "app.metadatachange.adapter.exchange.ExchangeDataSourceMetadataVersionProvider",
                "app.metadatachange.adapter.exchange.ExchangeQueryMetadataVersionProvider",
                "app.metadatachange.adapter.exchange.ExchangeTemplateMetadataVersionProvider",
                "reporting.application.definition.ReportDefinitionApplicationService",
                "reporting.application.port.ReportDefinitionRepository",
                "bi.application.dataset.BiDatasetApplicationService",
                "bi.application.semantic.BiSemanticApplicationService",
                "bi.application.chart.BiChartApplicationService",
                "bi.application.dashboard.BiDashboardApplicationService",
                "bi.application.port.BiDatasetRepository", "bi.application.port.BiSemanticRepository",
                "bi.application.port.BiChartRepository", "bi.application.port.BiDashboardRepository",
                "dataexchange.application.common.ExchangeApprovalService")) {
            Class type = Class.forName("io.saasforge." + name);
            configured = configured.withBean(type, () -> mock(type));
        }
        configured.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(MetadataPublicationProvider.class).values())
                    .extracting(MetadataPublicationProvider::resourceType)
                    .containsExactlyInAnyOrder("REPORT", "BI_DATASET", "BI_DIMENSION", "BI_METRIC", "BI_CHART",
                            "BI_DASHBOARD", "EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY", "EXCHANGE_TEMPLATE");
        });
    }
}
