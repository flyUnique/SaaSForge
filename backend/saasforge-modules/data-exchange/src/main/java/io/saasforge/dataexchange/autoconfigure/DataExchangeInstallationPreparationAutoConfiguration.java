package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;


@AutoConfiguration(after = DataExchangeNativeApplicationAutoConfiguration.class, afterName = {"io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration"})
public class DataExchangeInstallationPreparationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationPreparationService.class)
    @ConditionalOnBean({ExchangeDataSourceRepository.class, ExchangeQueryRepository.class, ExchangeInstallationCandidateRepository.class,
            DataSourceConfigurationRevisionService.class, ExchangeInstallationValidationService.class,
            ExchangeTemplateRepository.class, ExchangeTemplateDefinitionValidator.class, ImportHandlerRegistry.class,
            MetadataOwnerAuthorizationPort.class, PlatformTransactionManager.class})
    public ExchangeInstallationPreparationService exchangeInstallationPreparationService(ExchangeDataSourceRepository sources,
            ExchangeQueryRepository queries, ExchangeInstallationCandidateRepository candidates, DataSourceConfigurationRevisionService configurations,
            ExchangeTemplateRepository templates, ExchangeTemplateDefinitionValidator templateValidator, ImportHandlerRegistry handlers,
            ExchangeInstallationValidationService validation, MetadataOwnerAuthorizationPort access,
            PlatformTransactionManager transactions) {
        return new ExchangeInstallationPreparationService(sources, queries, templates, templateValidator, handlers, candidates, configurations, validation, access,
                new TransactionTemplate(transactions), MybatisPlusIdGenerator::nextId);
    }
}
