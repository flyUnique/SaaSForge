package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardValidator;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.chart.BiChartValidator;
import io.saasforge.bi.application.chart.BiResultShaper;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.dataset.BiDatasetValidator;
import io.saasforge.bi.application.dataset.PublishedQueryCatalogService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.port.BiDashboardRendererCatalogPort;
import io.saasforge.bi.application.port.BiDashboardRendererDefinition;
import io.saasforge.bi.application.dashboard.RegisteredBiDashboardRenderers;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.function.LongSupplier;

@AutoConfiguration(
        after = {
                BiPersistenceAutoConfiguration.class,
                BiDataExchangeAdapterAutoConfiguration.class
        },
        before = BiRuntimeAutoConfiguration.class
)
@ConditionalOnBean({
        BiDashboardRepository.class,
        BiChartRepository.class,
        BiDatasetRepository.class,
        BiSemanticRepository.class,
        PlatformTransactionManager.class
})
public class BiApplicationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock biClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(name = "biIdSupplier")
    LongSupplier biIdSupplier() {
        return MybatisPlusIdGenerator::nextId;
    }

    @Bean
    @ConditionalOnMissingBean(TransactionOperations.class)
    TransactionOperations biTransactionOperations(
            PlatformTransactionManager transactionManager
    ) {
        return new TransactionTemplate(transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean(BiPermissionCatalogPort.class)
    BiPermissionCatalogPort biPermissionCatalogPort() {
        return (appId, permissionCode) -> false;
    }

    @Bean
    @ConditionalOnMissingBean(BiDatasetSchemaContract.class)
    BiDatasetSchemaContract biDatasetSchemaContract(ObjectMapper objectMapper) {
        return new BiDatasetSchemaContract(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(BiDatasetValidator.class)
    BiDatasetValidator biDatasetValidator(
            BiDatasetSchemaContract schemaContract,
            Clock clock
    ) {
        return new BiDatasetValidator(schemaContract, clock);
    }

    @Bean
    @ConditionalOnMissingBean(BiSemanticValidator.class)
    BiSemanticValidator biSemanticValidator(
            BiDatasetSchemaContract schemaContract,
            Clock clock
    ) {
        return new BiSemanticValidator(schemaContract, clock);
    }

    @Bean
    @ConditionalOnMissingBean(BiChartValidator.class)
    BiChartValidator biChartValidator(Clock clock) {
        return new BiChartValidator(clock);
    }

    @Bean
    @ConditionalOnMissingBean(BiDashboardRendererCatalogPort.class)
    BiDashboardRendererCatalogPort biDashboardRendererCatalog(ObjectProvider<BiDashboardRendererDefinition> deployed) {
        return new RegisteredBiDashboardRenderers(deployed.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(BiDashboardValidator.class)
    BiDashboardValidator biDashboardValidator(BiPermissionCatalogPort permissionCatalog, BiDashboardRendererCatalogPort renderers, Clock clock) {
        return new BiDashboardValidator(permissionCatalog, renderers, clock);
    }

    @Bean
    @ConditionalOnMissingBean(BiResultShaper.class)
    BiResultShaper biResultShaper(BiDatasetSchemaContract schemaContract) {
        return new BiResultShaper(schemaContract);
    }

    @Bean
    @ConditionalOnMissingBean(BiDashboardApplicationService.class)
    BiDashboardApplicationService biDashboardApplicationService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDashboardValidator validator,

            ObjectProvider<BiMetrics> metrics,
            Clock clock,
            LongSupplier biIdSupplier,
            TransactionOperations transactionOperations
    ) {
        return new BiDashboardApplicationService(
                dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                validator, clock, biIdSupplier, transactionOperations,
                metrics.getIfAvailable(() -> NoopBiMetrics.INSTANCE));
    }

    @Bean
    @ConditionalOnMissingBean(PublishedQueryCatalogService.class)
    @ConditionalOnBean(BiDatasetQueryPort.class)
    PublishedQueryCatalogService publishedQueryCatalogService(
            BiDatasetQueryPort queryPort,
            BiDatasetSchemaContract schemaContract
    ) {
        return new PublishedQueryCatalogService(queryPort, schemaContract);
    }

    @Bean
    @ConditionalOnMissingBean(BiDatasetApplicationService.class)
    @ConditionalOnBean(BiDatasetQueryPort.class)
    BiDatasetApplicationService biDatasetApplicationService(
            BiDatasetRepository datasetRepository,
            BiDatasetQueryPort queryPort,
            BiDatasetValidator validator,
            BiDatasetSchemaContract schemaContract,

            ObjectProvider<BiMetrics> metrics,
            Clock clock,
            LongSupplier biIdSupplier,
            TransactionOperations transactionOperations
    ) {
        return new BiDatasetApplicationService(
                datasetRepository, queryPort, validator, schemaContract, clock, biIdSupplier,
                transactionOperations,
                metrics.getIfAvailable(() -> NoopBiMetrics.INSTANCE));
    }

    @Bean
    @ConditionalOnMissingBean(BiSemanticApplicationService.class)
    BiSemanticApplicationService biSemanticApplicationService(
            BiSemanticRepository semanticRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticValidator validator,

            ObjectProvider<BiMetrics> metrics,
            Clock clock,
            LongSupplier biIdSupplier,
            TransactionOperations transactionOperations
    ) {
        return new BiSemanticApplicationService(
                semanticRepository, datasetRepository, validator, clock, biIdSupplier,
                transactionOperations,
                metrics.getIfAvailable(() -> NoopBiMetrics.INSTANCE));
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.bi.application.release.BiDimensionInstallationService.class)
    @ConditionalOnBean(BiNativePublicationRepository.class)
    io.saasforge.bi.application.release.BiDimensionInstallationService biDimensionInstallationService(
            BiDatasetRepository datasets, BiSemanticRepository semantics, BiNativePublicationRepository publications,
            BiSemanticValidator validator, TransactionOperations transactions, Clock clock, LongSupplier biIdSupplier) {
        return new io.saasforge.bi.application.release.BiDimensionInstallationService(
                datasets, semantics, publications, validator, transactions, clock, biIdSupplier);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.bi.application.release.BiChartInstallationService.class)
    @ConditionalOnBean(BiNativePublicationRepository.class)
    io.saasforge.bi.application.release.BiChartInstallationService biChartInstallationService(
            BiDatasetRepository datasets, BiSemanticRepository semantics, BiChartRepository charts,
            BiNativePublicationRepository publications, BiChartValidator validator, TransactionOperations transactions,
            Clock clock, LongSupplier biIdSupplier) {
        return new io.saasforge.bi.application.release.BiChartInstallationService(
                datasets, semantics, charts, publications, validator, transactions, clock, biIdSupplier);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.bi.application.release.BiDashboardInstallationService.class)
    @ConditionalOnBean(BiNativePublicationRepository.class)
    io.saasforge.bi.application.release.BiDashboardInstallationService biDashboardInstallationService(
            BiDashboardRepository dashboards, BiChartRepository charts, BiSemanticRepository semantics,
            io.saasforge.bi.application.release.BiChartInstallationService chartService,
            BiNativePublicationRepository publications, BiDashboardValidator validator, TransactionOperations transactions,
            Clock clock, LongSupplier biIdSupplier) {
        return new io.saasforge.bi.application.release.BiDashboardInstallationService(
                dashboards, charts, semantics, chartService, publications, validator, transactions, clock, biIdSupplier);
    }

    @Bean
    @ConditionalOnMissingBean(BiNativeApplicationService.class)
    @ConditionalOnBean({BiDatasetQueryPort.class, BiNativePublicationRepository.class})
    BiNativeApplicationService biNativeApplicationService(BiDatasetRepository datasets,
            BiSemanticRepository semantics, BiDatasetQueryPort queries, BiMetadataReleaseService releases,
            BiNativePublicationRepository publications,
            BiDatasetValidator datasetValidator, BiSemanticValidator metricValidator, Clock clock, LongSupplier biIdSupplier) {
        return new BiNativeApplicationService(datasets, semantics, queries, releases, publications,
                datasetValidator, metricValidator, clock, biIdSupplier);
    }

    @Bean
    @ConditionalOnMissingBean(BiMetadataReleaseService.class)
    @ConditionalOnBean(BiDatasetQueryPort.class)
    BiMetadataReleaseService biMetadataReleaseService(
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetQueryPort queryPort,
            BiDatasetSchemaContract schemaContract,
            BiDatasetValidator datasetValidator,
            BiSemanticValidator semanticValidator,
            Clock clock,
            LongSupplier biIdSupplier,
            TransactionOperations transactionOperations
    ) {
        return new BiMetadataReleaseService(
                datasetRepository, semanticRepository, queryPort, schemaContract, datasetValidator, semanticValidator,
                clock, biIdSupplier, transactionOperations);
    }

    @Bean
    @ConditionalOnMissingBean(BiChartApplicationService.class)
    BiChartApplicationService biChartApplicationService(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiChartValidator validator,
            BiResultShaper resultShaper,

            ObjectProvider<BiMetrics> metrics,
            Clock clock,
            LongSupplier biIdSupplier,
            TransactionOperations transactionOperations
    ) {
        return new BiChartApplicationService(
                chartRepository, datasetRepository, semanticRepository, validator, resultShaper,
                clock, biIdSupplier, transactionOperations,
                metrics.getIfAvailable(() -> NoopBiMetrics.INSTANCE));
    }
}
