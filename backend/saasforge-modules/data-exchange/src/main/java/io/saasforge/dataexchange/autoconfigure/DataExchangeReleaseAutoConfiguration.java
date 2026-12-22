package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.BoundSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@AutoConfiguration(after = {
        DataExchangeRuntimeAutoConfiguration.class,
        DataExchangeDataSourceAutoConfiguration.class,
        DataExchangePersistenceAutoConfiguration.class
}, afterName = {"org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
        "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration"})
public class DataExchangeReleaseAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationService.class)
    @ConditionalOnBean({ExchangeDataSourceRepository.class, ExchangeQueryRepository.class,
            ExchangeTemplateRepository.class, MetadataOwnerAuthorizationPort.class, ExchangeFilePort.class, ImportHandlerRegistry.class})
    public ExchangeInstallationService exchangeInstallationService(ExchangeDataSourceRepository sources,
            ExchangeQueryRepository queries, ExchangeTemplateRepository templates, MetadataOwnerAuthorizationPort authorization, ExchangeFilePort files, ImportHandlerRegistry handlers) {
        return new ExchangeInstallationService(sources, queries, templates, authorization, files, handlers);
    }

    @Bean
    @ConditionalOnMissingBean(QueryVersionBindingService.class)
    @ConditionalOnBean({QueryVersionBindingRepository.class, ExchangeQueryRepository.class,
            DataSourceConfigurationRevisionService.class})
    public QueryVersionBindingService queryVersionBindingService(QueryVersionBindingRepository bindings,
            ExchangeQueryRepository queries, DataSourceConfigurationRevisionService revisions) {
        return new QueryVersionBindingService(bindings, queries, revisions);
    }

}
