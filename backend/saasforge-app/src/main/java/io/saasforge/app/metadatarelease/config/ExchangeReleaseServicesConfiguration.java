package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationWorkbookAdapter;
import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.ExchangeReleaseServices;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer;
import io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.dataexchange.autoconfigure.DataExchangeInstallationPreparationAutoConfiguration;
import io.saasforge.dataexchange.autoconfigure.DataExchangeInstallationFinalizerAutoConfiguration;
import io.saasforge.dataexchange.autoconfigure.DataExchangeInstallationReuseAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {ExchangeSourceExportConfiguration.class, ExchangeInstallationFileConfiguration.class,
        DataExchangeInstallationPreparationAutoConfiguration.class, DataExchangeInstallationReuseAutoConfiguration.class,
        DataExchangeInstallationFinalizerAutoConfiguration.class})
@ConditionalOnBean({ExchangePortableArtifactExporter.class, ExchangeInstallationPreparationService.class,
        ExchangeInstallationValidationService.class, ExchangeInstallationReuseService.class, ExchangeInstallationCandidateRepository.class,
        ExchangeInstallationFinalizer.class, ExchangeInstallationWorkbookAdapter.class, DataSourceConfigurationRevisionService.class,
        ExchangeDataSourceRepository.class, ExchangeQueryRepository.class, ExchangeTemplateRepository.class, ImportHandlerRegistry.class,
        MetadataOwnerAuthorizationPort.class, PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class ExchangeReleaseServicesConfiguration {
    @Bean
    @ConditionalOnMissingBean
    ExchangeReleaseServices exchangeReleaseServices(ExchangePortableArtifactExporter exporter, ExchangeInstallationPreparationService preparation,
            ExchangeInstallationValidationService validation, ExchangeInstallationReuseService reuse, ExchangeInstallationCandidateRepository candidates,
            ExchangeInstallationFinalizer finalizer, ExchangeInstallationWorkbookAdapter workbooks, DataSourceConfigurationRevisionService configurations,
            ExchangeDataSourceRepository sources, ExchangeQueryRepository queries, ExchangeTemplateRepository templates, ImportHandlerRegistry handlers,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new ExchangeReleaseServices(exporter, preparation, validation, reuse, candidates, finalizer, workbooks, configurations,
                sources, queries, templates, handlers, owners, json, mapper, clock);
    }
}
