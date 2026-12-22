package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ReportApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.ReportReferenceAdmissionAdapter;
import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import io.saasforge.reporting.autoconfigure.ReportingApplicationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;


@AutoConfiguration(after = {ExchangeContributorConfiguration.class, BiApplicationAutoConfiguration.class,
        ReportingApplicationAutoConfiguration.class}, before = MetadataApplicationConfiguration.class)
@ConditionalOnBean({ExchangeQueryRepository.class, BiMetadataReleaseService.class,
        BiDatasetRepository.class, BiSemanticRepository.class, ReportNativeApplicationService.class,
        ReportMetadataReleaseService.class, ReportDefinitionRepository.class})
public class ReportingMetadataApplicationConfiguration {
    @Bean
    @ConditionalOnBean({ReportVersionRepository.class, ReportBiReadPort.class})
    @ConditionalOnMissingBean(ReportReferenceAdmissionPort.class)
    ReportReferenceAdmissionPort reportReferenceAdmissionPort(ExchangeQueryRepository queries, BiDatasetRepository datasets,
            BiSemanticRepository metrics, ReportDefinitionRepository definitions, ReportVersionRepository versions, ReportBiReadPort bi) {
        return new ReportReferenceAdmissionAdapter(queries, datasets, metrics, definitions, versions, bi);
    }
    @Bean
    @ConditionalOnMissingBean(ReportApplicationContributor.class)
    ReportApplicationContributor reportApplicationContributor(ReportNativeApplicationService service, ReportMetadataReleaseService releases,
            ReportDefinitionRepository definitions, BiMetadataReleaseService bi, BiDatasetRepository datasets, BiSemanticRepository metrics) {
        return new ReportApplicationContributor(service, releases, definitions, bi, datasets, metrics);
    }
}
