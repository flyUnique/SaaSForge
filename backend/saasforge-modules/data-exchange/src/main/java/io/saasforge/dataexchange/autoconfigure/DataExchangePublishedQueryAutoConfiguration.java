package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;

@AutoConfiguration(after = {DataExchangeRuntimeAutoConfiguration.class, DataExchangeReleaseAutoConfiguration.class})
public class DataExchangePublishedQueryAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(PublishedExchangeQueryReadService.class)
    @ConditionalOnBean({
            ExchangeQueryRepository.class,
            ExchangeDataSourceRepository.class,
            SqlSafetyValidator.class,
            SqlQueryExecutor.class,
            DataExchangeProperties.class,
            ObjectMapper.class,
            DataScopeGuardProfileRegistry.class,
            QueryVersionBindingService.class
    })
    public PublishedExchangeQueryReadService publishedExchangeQueryReadService(
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            SqlSafetyValidator safetyValidator,
            SqlQueryExecutor queryExecutor,
            DataExchangeProperties properties,
            ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry dataScopeProfiles,
            ObjectProvider<ExchangeReleaseAccessPort> releaseAccess,
            QueryVersionBindingService bindings
    ) {
        return new PublishedExchangeQueryReadService(
                queries,
                dataSources,
                safetyValidator,
                queryExecutor,
                properties,
                objectMapper,
                dataScopeProfiles,
                releaseAccess.getIfAvailable(ExchangeReleaseAccessPort::denyAll), bindings
        );
    }
}
