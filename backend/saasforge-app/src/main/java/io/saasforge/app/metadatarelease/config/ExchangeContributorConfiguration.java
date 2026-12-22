package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangeReleaseServices;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = ExchangeReleaseServicesConfiguration.class)
@ConditionalOnBean(ExchangeReleaseServices.class)
public class ExchangeContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "exchangeDataSourceMetadataContributor")
    ExchangeMetadataContributor exchangeDataSourceMetadataContributor(ExchangeReleaseServices services) {
        return new ExchangeMetadataContributor(ExchangeResourceType.DATA_SOURCE, services);
    }

    @Bean
    @ConditionalOnMissingBean(name = "exchangeQueryMetadataContributor")
    ExchangeMetadataContributor exchangeQueryMetadataContributor(ExchangeReleaseServices services) {
        return new ExchangeMetadataContributor(ExchangeResourceType.QUERY, services);
    }

    @Bean
    @ConditionalOnMissingBean(name = "exchangeTemplateMetadataContributor")
    ExchangeMetadataContributor exchangeTemplateMetadataContributor(ExchangeReleaseServices services) {
        return new ExchangeMetadataContributor(ExchangeResourceType.TEMPLATE, services);
    }
}
