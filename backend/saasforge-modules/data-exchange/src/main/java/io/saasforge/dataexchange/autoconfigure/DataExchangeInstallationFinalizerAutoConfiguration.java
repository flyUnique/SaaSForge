package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = DataExchangeNativeApplicationAutoConfiguration.class)
public class DataExchangeInstallationFinalizerAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationFinalizer.class)
    @ConditionalOnBean({ExchangeInstallationCandidateRepository.class, ExchangeInstallationValidationService.class,
            ExchangeDataSourceRepository.class, ExchangeQueryRepository.class, ExchangeTemplateRepository.class,
            QueryVersionBindingRepository.class, MetadataOwnerAuthorizationPort.class, Clock.class})
    public ExchangeInstallationFinalizer exchangeInstallationFinalizer(ExchangeInstallationCandidateRepository candidates,
            ExchangeInstallationValidationService validation, ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, QueryVersionBindingRepository bindings, MetadataOwnerAuthorizationPort access, Clock clock) {
        return new ExchangeInstallationFinalizer(candidates, validation, sources, queries, templates, bindings, access, clock);
    }
}
