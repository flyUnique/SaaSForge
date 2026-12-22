package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationReviewAdapter;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReviewQueryService;
import io.saasforge.dataexchange.autoconfigure.DataExchangeNativeApplicationAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DataExchangeNativeApplicationAutoConfiguration.class, MetadataReleasePersistenceAutoConfiguration.class})
@ConditionalOnBean({ExchangeInstallationCandidateRepository.class, ExchangeInstallationApprovalService.class, MetadataOwnerAuthorizationPort.class,
        ReleaseInstallationRepository.class, InstallationMaterialRepository.class})
public class ExchangeInstallationReviewConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationReviewQueryService.class)
    ExchangeInstallationReviewQueryService exchangeInstallationReviewQueryService(ExchangeInstallationCandidateRepository candidates,
            MetadataOwnerAuthorizationPort ownership) { return new ExchangeInstallationReviewQueryService(candidates, ownership); }

    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationReviewAdapter.class)
    ExchangeInstallationReviewAdapter exchangeInstallationReviewAdapter(ReleaseInstallationRepository installations,
            InstallationMaterialRepository materials, ExchangeInstallationReviewQueryService queries, ExchangeInstallationApprovalService approvals) {
        return new ExchangeInstallationReviewAdapter(installations, materials, queries, approvals);
    }
}
