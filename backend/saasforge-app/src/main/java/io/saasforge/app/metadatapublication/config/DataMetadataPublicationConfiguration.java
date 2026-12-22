package io.saasforge.app.metadatapublication.config;

import io.saasforge.app.metadatachange.adapter.ReportMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiChartMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiDashboardMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiDatasetMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiDimensionMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiMetricMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeDataSourceMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeQueryMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeTemplateMetadataVersionProvider;
import io.saasforge.app.metadatachange.config.BiMetadataVersionConfiguration;
import io.saasforge.app.metadatachange.config.ExchangeMetadataVersionConfiguration;
import io.saasforge.app.metadatachange.config.ReportMetadataVersionConfiguration;
import io.saasforge.app.metadatapublication.adapter.data.BiMetadataPublicationProvider;
import io.saasforge.app.metadatapublication.adapter.data.ExchangeMetadataPublicationProvider;
import io.saasforge.app.metadatapublication.adapter.data.ReportMetadataPublicationProvider;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.autoconfigure.DataExchangeRuntimeAutoConfiguration;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.autoconfigure.ReportingApplicationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {BiApplicationAutoConfiguration.class, DataExchangeRuntimeAutoConfiguration.class,
        ReportingApplicationAutoConfiguration.class, BiMetadataVersionConfiguration.class,
        ExchangeMetadataVersionConfiguration.class, ReportMetadataVersionConfiguration.class},
        beforeName = "io.saasforge.app.metadatapublication.config.MetadataPublicationConfiguration", afterName = {"io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration"})
public class DataMetadataPublicationConfiguration {
    @Bean
    @ConditionalOnBean({ReportMetadataVersionProvider.class, ReportDefinitionApplicationService.class, ReportDefinitionRepository.class})
    @ConditionalOnMissingBean(name = "reportMetadataPublicationProvider")
    ReportMetadataPublicationProvider reportMetadataPublicationProvider(ReportMetadataVersionProvider history,
            ReportDefinitionApplicationService service, ReportDefinitionRepository definitions) {
        return new ReportMetadataPublicationProvider(history, service, definitions);
    }

    @Bean
    @ConditionalOnBean({BiDatasetMetadataVersionProvider.class, BiDatasetApplicationService.class, BiDatasetRepository.class})
    @ConditionalOnMissingBean(name = "biDatasetMetadataPublicationProvider")
    BiMetadataPublicationProvider biDatasetMetadataPublicationProvider(BiDatasetMetadataVersionProvider history,
            BiDatasetApplicationService service, BiDatasetRepository repository) {
        return BiMetadataPublicationProvider.dataset(history, service, repository);
    }

    @Bean
    @ConditionalOnBean({BiDimensionMetadataVersionProvider.class, BiSemanticApplicationService.class, BiSemanticRepository.class})
    @ConditionalOnMissingBean(name = "biDimensionMetadataPublicationProvider")
    BiMetadataPublicationProvider biDimensionMetadataPublicationProvider(BiDimensionMetadataVersionProvider history,
            BiSemanticApplicationService service, BiSemanticRepository repository) {
        return BiMetadataPublicationProvider.dimension(history, service, repository);
    }

    @Bean
    @ConditionalOnBean({BiMetricMetadataVersionProvider.class, BiSemanticApplicationService.class, BiSemanticRepository.class})
    @ConditionalOnMissingBean(name = "biMetricMetadataPublicationProvider")
    BiMetadataPublicationProvider biMetricMetadataPublicationProvider(BiMetricMetadataVersionProvider history,
            BiSemanticApplicationService service, BiSemanticRepository repository) {
        return BiMetadataPublicationProvider.metric(history, service, repository);
    }

    @Bean
    @ConditionalOnBean({BiChartMetadataVersionProvider.class, BiChartApplicationService.class, BiChartRepository.class})
    @ConditionalOnMissingBean(name = "biChartMetadataPublicationProvider")
    BiMetadataPublicationProvider biChartMetadataPublicationProvider(BiChartMetadataVersionProvider history,
            BiChartApplicationService service, BiChartRepository repository) {
        return BiMetadataPublicationProvider.chart(history, service, repository);
    }

    @Bean
    @ConditionalOnBean({BiDashboardMetadataVersionProvider.class, BiDashboardApplicationService.class, BiDashboardRepository.class})
    @ConditionalOnMissingBean(name = "biDashboardMetadataPublicationProvider")
    BiMetadataPublicationProvider biDashboardMetadataPublicationProvider(BiDashboardMetadataVersionProvider history,
            BiDashboardApplicationService service, BiDashboardRepository repository) {
        return BiMetadataPublicationProvider.dashboard(history, service, repository);
    }

    @Bean
    @ConditionalOnBean({ExchangeDataSourceMetadataVersionProvider.class, ExchangeApprovalService.class})
    @ConditionalOnMissingBean(name = "exchangeDataSourceMetadataPublicationProvider")
    ExchangeMetadataPublicationProvider exchangeDataSourceMetadataPublicationProvider(ExchangeDataSourceMetadataVersionProvider history,
            ExchangeApprovalService approvals) {
        return new ExchangeMetadataPublicationProvider(ExchangeResourceType.DATA_SOURCE, history, approvals);
    }

    @Bean
    @ConditionalOnBean({ExchangeQueryMetadataVersionProvider.class, ExchangeApprovalService.class})
    @ConditionalOnMissingBean(name = "exchangeQueryMetadataPublicationProvider")
    ExchangeMetadataPublicationProvider exchangeQueryMetadataPublicationProvider(ExchangeQueryMetadataVersionProvider history,
            ExchangeApprovalService approvals) {
        return new ExchangeMetadataPublicationProvider(ExchangeResourceType.QUERY, history, approvals);
    }

    @Bean
    @ConditionalOnBean({ExchangeTemplateMetadataVersionProvider.class, ExchangeApprovalService.class})
    @ConditionalOnMissingBean(name = "exchangeTemplateMetadataPublicationProvider")
    ExchangeMetadataPublicationProvider exchangeTemplateMetadataPublicationProvider(ExchangeTemplateMetadataVersionProvider history,
            ExchangeApprovalService approvals) {
        return new ExchangeMetadataPublicationProvider(ExchangeResourceType.TEMPLATE, history, approvals);
    }
}
