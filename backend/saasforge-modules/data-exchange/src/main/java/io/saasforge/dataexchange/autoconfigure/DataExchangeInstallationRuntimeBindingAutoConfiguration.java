package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DataExchangePersistenceAutoConfiguration.class, DataExchangeDataSourceAutoConfiguration.class})
@ConditionalOnBean({ExchangeInstallationCandidateRepository.class, ExchangeQueryRepository.class,
        QueryVersionBindingRepository.class, DataSourceConfigurationRevisionService.class})
public class DataExchangeInstallationRuntimeBindingAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationRuntimeBindingService.class)
    public ExchangeInstallationRuntimeBindingService exchangeInstallationRuntimeBindingService(ExchangeInstallationCandidateRepository candidates,
            ExchangeQueryRepository queries, QueryVersionBindingRepository bindings, DataSourceConfigurationRevisionService configurations) {
        return new ExchangeInstallationRuntimeBindingService(candidates, queries, bindings, configurations);
    }
}
