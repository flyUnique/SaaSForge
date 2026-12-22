package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.adapter.persistence.mybatis.ExchangeNativeMetadataDefinitions;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CacheCoreAutoConfiguration.class, before = DataExchangePersistenceAutoConfiguration.class)
public class DataExchangeMetadataCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionEntity> exchangeDataSourceNativeContentDefinition() {
        return ExchangeNativeMetadataDefinitions.EXCHANGE_DATA_SOURCE;
    }
    @Bean
    NativeMetadataContentDefinition<io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionEntity> exchangeQueryNativeContentDefinition() {
        return ExchangeNativeMetadataDefinitions.EXCHANGE_QUERY_VERSION;
    }
    @Bean
    NativeMetadataContentDefinition<io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionEntity> exchangeTemplateNativeContentDefinition() {
        return ExchangeNativeMetadataDefinitions.EXCHANGE_TEMPLATE;
    }
}
