package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ReportingReleaseAccessAdapter;
import io.saasforge.bi.autoconfigure.BiPersistenceAutoConfiguration;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.autoconfigure.DataExchangeDataSourceAutoConfiguration;
import io.saasforge.dataexchange.autoconfigure.DataExchangePersistenceAutoConfiguration;
import io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.autoconfigure.ReportingApplicationAutoConfiguration;
import io.saasforge.reporting.autoconfigure.ReportingPersistenceAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        before = ReportingApplicationAutoConfiguration.class,
        after = {
                MetadataReleasePersistenceAutoConfiguration.class,
                DataExchangePersistenceAutoConfiguration.class,
                io.saasforge.dataexchange.autoconfigure.DataExchangeInstallationRuntimeBindingAutoConfiguration.class,
                BiPersistenceAutoConfiguration.class,
                ReportingPersistenceAutoConfiguration.class
        })
@ConditionalOnBean({
        ReleaseInstallationRepository.class,
        ExchangeQueryRepository.class,
        ExchangeInstallationRuntimeBindingService.class,
        BiDatasetRepository.class,
        BiSemanticRepository.class,
        ReportVersionRepository.class
})
public class ReportingReleaseAccessConfiguration {

    @Bean
    @ConditionalOnMissingBean(ReleaseAdmissionService.class)
    ReleaseAdmissionService releaseAdmissionService(
            ReleaseInstallationRepository installations
    ) {
        return new ReleaseAdmissionService(installations);
    }

    @Bean
    @ConditionalOnMissingBean(ReportingReleaseAccessAdapter.class)
    ReportingReleaseAccessAdapter reportingReleaseAccessAdapter(
            ReleaseAdmissionService admissions,
            ReleaseInstallationRepository installations,
            ExchangeQueryRepository queries,
            ExchangeInstallationRuntimeBindingService queryBindings,
            BiDatasetRepository datasets,
            BiSemanticRepository semantics,
            ReportVersionRepository reports
    ) {
        return new ReportingReleaseAccessAdapter(
                admissions, installations, queries, queryBindings,
                datasets, semantics, reports);
    }
}
