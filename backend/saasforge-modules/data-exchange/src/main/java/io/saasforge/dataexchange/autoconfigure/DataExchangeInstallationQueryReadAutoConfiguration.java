package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = DataExchangeInstallationReuseAutoConfiguration.class)
@ConditionalOnBean({ExchangeInstallationCandidateRepository.class, ExchangeQueryRepository.class,
        ExchangeInstallationValidationService.class, ExchangeInstallationReuseService.class, MetadataOwnerAuthorizationPort.class})
public class DataExchangeInstallationQueryReadAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    ExchangeInstallationQueryReadService exchangeInstallationQueryReadService(ExchangeInstallationCandidateRepository candidates,
            ExchangeQueryRepository queries, ExchangeInstallationValidationService validation, ExchangeInstallationReuseService reuse,
            MetadataOwnerAuthorizationPort owners) {
        return new ExchangeInstallationQueryReadService(candidates, queries, validation, reuse, owners);
    }
}
