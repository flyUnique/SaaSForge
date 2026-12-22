package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.adapter.retention.BiDashboardExportRetentionContributor;
import io.saasforge.bi.application.dashboard.BiDatasetRuntime;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiPngAuthorizationService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiExportFilePort;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiReleaseAccessPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.config.BiProperties;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;

@AutoConfiguration(after = {
        BiRuntimePortAutoConfiguration.class,
        BiPersistenceAutoConfiguration.class,
        BiDataExchangeAdapterAutoConfiguration.class
})
@EnableConfigurationProperties(BiProperties.class)
public class BiRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(BiDatasetRuntime.class)
    @ConditionalOnBean(BiDatasetQueryPort.class)
    BiDatasetRuntime biDatasetRuntime(
            BiDatasetQueryPort queryPort,
            BiQueryCache cache,
            BiMetrics metrics,
            Clock clock
    ) {
        return new BiDatasetRuntime(queryPort, cache, metrics, clock);
    }

    @Bean
    @ConditionalOnMissingBean(PublishedDashboardQueryService.class)
    @ConditionalOnBean({
            BiDashboardRepository.class,
            BiChartRepository.class,
            BiDatasetRepository.class,
            BiSemanticRepository.class,
            BiDatasetQueryPort.class,
            BiPermissionCatalogPort.class,
            BiRuntimeLog.class
    })
    PublishedDashboardQueryService publishedDashboardQueryService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetRuntime datasetRuntime,
            BiPermissionCatalogPort permissionCatalog,
            BiRuntimeLog runtimeLog,
            Clock clock,
            BiMetrics metrics
    ) {
        return new PublishedDashboardQueryService(
                dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                datasetRuntime, permissionCatalog, runtimeLog, clock, metrics);
    }

    @Bean
    @ConditionalOnMissingBean(PublishedBiReadService.class)
    @ConditionalOnBean({
            BiDatasetRepository.class,
            BiSemanticRepository.class,
            BiDatasetQueryPort.class
    })
    PublishedBiReadService publishedBiReadService(
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetRuntime datasetRuntime,
            ObjectProvider<BiReleaseAccessPort> releaseAccess
    ) {
        return new PublishedBiReadService(
                datasetRepository, semanticRepository, datasetRuntime,
                releaseAccess.getIfAvailable(BiReleaseAccessPort::denyAll));
    }

    @Bean
    @ConditionalOnMissingBean(BiCsvExportService.class)
    @ConditionalOnBean({
            BiDashboardRepository.class,
            BiChartRepository.class,
            BiDatasetRepository.class,
            BiSemanticRepository.class,
            BiDatasetQueryPort.class,
            FileApplicationService.class,
            BiExportFilePort.class,

    })
    BiCsvExportService biCsvExportService(
            PublishedDashboardQueryService dashboardQueryService,
            BiExportFilePort exportFilePort,

            Clock clock,
            BiProperties properties
    ) {
        return new BiCsvExportService(
                dashboardQueryService, exportFilePort, clock,
                properties.getCsv().getValidity());
    }

    @Bean
    @ConditionalOnMissingBean(BiPngAuthorizationService.class)
    @ConditionalOnBean({
            BiDashboardRepository.class,
            BiChartRepository.class,
            BiDatasetRepository.class,
            BiSemanticRepository.class,
            BiDatasetQueryPort.class,

    })
    BiPngAuthorizationService biPngAuthorizationService(
            PublishedDashboardQueryService dashboardQueryService,

            Clock clock,
            BiProperties properties
    ) {
        return new BiPngAuthorizationService(
                dashboardQueryService, clock, properties.getCsv().getValidity());
    }



    @Bean
    @ConditionalOnMissingBean(BiDashboardExportRetentionContributor.class)
    @ConditionalOnBean({FileRepository.class, FileApplicationService.class})
    BiDashboardExportRetentionContributor biDashboardExportRetentionContributor(
            FileRepository fileRepository,
            FileApplicationService fileApplicationService,
            io.saasforge.security.AppContextResolver appContextResolver
    ) {
        return new BiDashboardExportRetentionContributor(
                fileRepository, fileApplicationService, appContextResolver);
    }
}
