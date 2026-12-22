package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.file.ExchangeTemplateSourceFileProvider;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.autoconfigure.DataExchangeReleaseAutoConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DataExchangeReleaseAutoConfiguration.class, IamPersistenceAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({ExchangeInstallationService.class, IamAuthenticationService.class, PortableArtifactJson.class})
public class ExchangeSourceExportConfiguration {
    @Bean
    @ConditionalOnMissingBean
    ExchangePortableArtifactExporter exchangePortableArtifactExporter(ExchangeInstallationService service, PortableArtifactJson json,
            IamAuthenticationService authentication) {
        return new ExchangePortableArtifactExporter(service, json, authentication);
    }

    @Bean
    @ConditionalOnMissingBean
    ExchangeTemplateSourceFileProvider exchangeTemplateSourceFileProvider(ExchangePortableArtifactExporter exporter) {
        return new ExchangeTemplateSourceFileProvider(exporter);
    }
}
