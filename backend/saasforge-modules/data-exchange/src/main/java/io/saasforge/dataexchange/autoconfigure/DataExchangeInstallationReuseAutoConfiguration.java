package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after = {DataExchangeReleaseAutoConfiguration.class, DataExchangeNativeApplicationAutoConfiguration.class})
@ConditionalOnBean({ExchangeDataSourceRepository.class, ExchangeQueryRepository.class, ExchangeTemplateRepository.class,
        ExchangeInstallationService.class, ExchangeInstallationCandidateRepository.class, ExchangeInstallationValidationService.class,
        DataSourceConfigurationRevisionService.class, MetadataOwnerAuthorizationPort.class, PlatformTransactionManager.class})
public class DataExchangeInstallationReuseAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    ExchangeInstallationReuseService exchangeInstallationReuseService(ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, ExchangeInstallationService exports, ExchangeInstallationCandidateRepository records,
            ExchangeInstallationValidationService validation, DataSourceConfigurationRevisionService configurations,
            ObjectProvider<ExchangeSecretCipher> cipher, MetadataOwnerAuthorizationPort access, PlatformTransactionManager transactions) {
        return new ExchangeInstallationReuseService(sources, queries, templates, exports, records, validation, configurations,
                cipher.getIfAvailable(), access, new TransactionTemplate(transactions));
    }
}
