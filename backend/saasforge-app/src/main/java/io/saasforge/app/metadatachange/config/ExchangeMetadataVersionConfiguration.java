package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.exchange.ExchangeDataSourceMetadataVersionProvider;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeQueryMetadataVersionProvider;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeTemplateMetadataVersionProvider;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.autoconfigure.DataExchangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DataExchangePersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({ExchangeDataSourceRepository.class, ExchangeQueryRepository.class, ExchangeTemplateRepository.class, MetadataRevisionRepository.class})
public class ExchangeMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExchangeDataSourceMetadataVersionProvider.class)
    ExchangeDataSourceMetadataVersionProvider exchangeDataSourceMetadataVersionProvider(ExchangeDataSourceRepository repository, MetadataSnapshotCodec codec) {
        return new ExchangeDataSourceMetadataVersionProvider(repository, codec);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeQueryMetadataVersionProvider.class)
    ExchangeQueryMetadataVersionProvider exchangeQueryMetadataVersionProvider(ExchangeQueryRepository repository, MetadataSnapshotCodec codec) {
        return new ExchangeQueryMetadataVersionProvider(repository, codec);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeTemplateMetadataVersionProvider.class)
    ExchangeTemplateMetadataVersionProvider exchangeTemplateMetadataVersionProvider(ExchangeTemplateRepository repository, MetadataSnapshotCodec codec) {
        return new ExchangeTemplateMetadataVersionProvider(repository, codec);
    }
}
