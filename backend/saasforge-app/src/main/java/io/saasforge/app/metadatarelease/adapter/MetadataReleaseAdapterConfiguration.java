package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.dataexchange.autoconfigure.DataExchangeReleaseAutoConfiguration;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.app.metadatarelease.config.ExchangeSourceExportConfiguration;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportPortableReferenceCodec;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.reporting.autoconfigure.ReportingApplicationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;

import javax.sql.DataSource;

@AutoConfiguration(after = {
        io.saasforge.app.metadatarelease.config.BiMetadataContributorConfiguration.class,
        DataExchangeReleaseAutoConfiguration.class,
        ExchangeSourceExportConfiguration.class,
        IamPersistenceAutoConfiguration.class,
        BiApplicationAutoConfiguration.class,
        ReportingApplicationAutoConfiguration.class
})
@ConditionalOnBean({
        ExchangeInstallationService.class,
        BiMetadataReleaseService.class,
        ReportMetadataReleaseService.class,
        ReportPortableReferenceCodec.class,
        ReportCanonicalJson.class,
        ReportRendererCatalog.class
})
public class MetadataReleaseAdapterConfiguration {

    @Bean
    @ConditionalOnBean({ReportDefinitionRepository.class, ReportVersionRepository.class, ReportVersionDependencyRepository.class,
            BiDatasetRepository.class, BiSemanticRepository.class, ExchangeQueryRepository.class,
            PublishedExchangeQueryReadService.class, ReportBiReadPort.class, ReportFunctionRegistry.class})
    @ConditionalOnMissingBean(ReportNativeRouteAdapter.class)
    ReportNativeRouteAdapter reportNativeRouteAdapter(ReportDefinitionRepository definitions, ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies, BiDatasetRepository datasets, BiSemanticRepository metrics,
            ExchangeQueryRepository queries, PublishedExchangeQueryReadService queryRead, ReportBiReadPort biRead,
            ReportFunctionRegistry functions, ReportRendererCatalog renderers) {
        return new ReportNativeRouteAdapter(definitions, versions, dependencies, datasets, metrics, queries, queryRead, biRead, functions, renderers);
    }

    @Bean
    @ConditionalOnBean({io.saasforge.metadatarelease.core.ReleaseAdmissionService.class,
            io.saasforge.metadatarelease.port.ReleaseInstallationRepository.class})
    @ConditionalOnMissingBean(name = "reportRouteResource")
    ReportRouteResource reportRouteResource(ReportDefinitionRepository definitions,ReportVersionRepository versions,
            ReportNativeRouteAdapter nativeVersions,io.saasforge.metadatarelease.port.ReleaseInstallationRepository installations,
            io.saasforge.metadatarelease.core.ReleaseAdmissionService admissions,
            io.saasforge.reporting.application.common.ReportAccessPolicy permissions, IamTenantRepository tenants) {
        return new ReportRouteResource(definitions,versions,nativeVersions,installations,admissions,permissions,tenants);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportFrontendCapabilityCatalog reportFrontendCapabilityCatalog(
            ObjectMapper objectMapper,
            PortableArtifactJson portableJson
    ) {
        return new ReportFrontendCapabilityCatalog(objectMapper, portableJson);
    }

    @Bean
    @ConditionalOnMissingBean(name = "reportVersionMetadataContributor")
    ReportVersionMetadataContributor reportVersionMetadataContributor(
            ReportMetadataReleaseService releases,
            ReportPortableReferenceCodec codec,
            ReportCanonicalJson reportJson,
            BiDatasetMetadataContributor datasets,
            BiMetricMetadataContributor metrics,
            ReportFrontendCapabilityCatalog frontendCapabilities,
            ReportRendererCatalog rendererCatalog,
            PortableArtifactJson portableJson,
            ObjectMapper objectMapper, java.time.Clock clock
    ) {
        return new ReportVersionMetadataContributor(
                releases, codec, reportJson, datasets, metrics, frontendCapabilities,
                rendererCatalog, portableJson, objectMapper, clock);
    }

    @Bean
    @ConditionalOnMissingBean(ReportReleaseObservationAdapter.class)
    ReportReleaseObservationAdapter reportReleaseObservationAdapter(
            DataSource dataSource,
            ReportOperationsQueryService operations
    ) {
        return new ReportReleaseObservationAdapter(dataSource, operations);
    }

}
