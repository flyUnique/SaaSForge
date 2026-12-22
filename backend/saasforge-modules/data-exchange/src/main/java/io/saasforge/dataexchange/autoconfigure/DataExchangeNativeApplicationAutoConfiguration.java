package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {DataExchangeReleaseAutoConfiguration.class, DataExchangeRuntimeAutoConfiguration.class}, afterName = {"io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration"})
public class DataExchangeNativeApplicationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationValidationService.class)
    @ConditionalOnBean({ExchangeInstallationCandidateRepository.class, MetadataOwnerAuthorizationPort.class,
            ExchangeDataSourceRepository.class, ExchangeQueryRepository.class,
            ExchangeTemplateRepository.class, DataSourceConfigurationRevisionService.class,
            ExchangeDataSourceConnectionTester.class,
            PreparationDataSourceConnectionFactory.class,
            PreparedSqlOutputSchemaInferer.class,
            SqlSafetyValidator.class,
            ExchangeTemplateDefinitionValidator.class,
            ExchangeFilePort.class,
            ImportHandlerRegistry.class, QueryVersionBindingRepository.class, PlatformTransactionManager.class})
    public ExchangeInstallationValidationService exchangeInstallationValidationService(
            ExchangeInstallationCandidateRepository candidates, MetadataOwnerAuthorizationPort access,
            ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, DataSourceConfigurationRevisionService configurations,
            ExchangeDataSourceConnectionTester connectionTests,
            PreparationDataSourceConnectionFactory connections,
            PreparedSqlOutputSchemaInferer schemas,
            SqlSafetyValidator safety,
            ExchangeTemplateDefinitionValidator templateValidator,
            ExchangeFilePort files,
            ImportHandlerRegistry handlers, QueryVersionBindingRepository queryBindings,
            PlatformTransactionManager transactionManager) {
        return new ExchangeInstallationValidationService(candidates, sources, queries,
                templates, configurations, connectionTests, connections, schemas, safety, templateValidator, files, handlers, queryBindings, access, new TransactionTemplate(transactionManager));
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationApprovalService.class)
    @ConditionalOnBean({ExchangeInstallationCandidateRepository.class, MetadataOwnerAuthorizationPort.class, Clock.class})
    public ExchangeInstallationApprovalService exchangeInstallationApprovalService(ExchangeInstallationCandidateRepository candidates,
            MetadataOwnerAuthorizationPort ownership, Clock clock) {
        return new ExchangeInstallationApprovalService(candidates, ownership, clock);
    }

}
