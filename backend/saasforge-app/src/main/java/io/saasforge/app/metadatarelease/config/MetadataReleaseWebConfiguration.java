package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.credential.releasetarget.ManagedReleaseTargets;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialAuthority;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.metadatarelease.adapter.MetadataReleaseAdapterConfiguration;
import io.saasforge.app.metadatarelease.adapter.ReportDatasetReleaseAdapter;
import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.metadatarelease.adapter.http.HttpReleaseTransport;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.ReleaseBundleService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.ReleaseReferenceGuard;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleaseTargetRegistrationPort;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.reporting.autoconfigure.ReportingRuntimeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {
        MetadataReleaseAdapterConfiguration.class,
        MetadataReleaseRuntimeConfiguration.class,
        MetadataActivationConfiguration.class, io.saasforge.app.metadatachange.routing.MetadataRouteConfiguration.class,
        ReportingRuntimeAutoConfiguration.class,
        AppContextResolverConfiguration.class
})
@EnableConfigurationProperties(MetadataReleaseProperties.class)
@ConditionalOnBean({
        ReleaseInstallationRepository.class,
        ReleasePromotionRepository.class,
        PortableArtifactJson.class,
        MetadataContributor.class
})
public class MetadataReleaseWebConfiguration {

    @Bean
    @ConditionalOnBean({io.saasforge.metadatarelease.core.routing.RouteService.class,BiDatasetRepository.class,ReleaseAdmissionService.class})
    @ConditionalOnMissingBean(ReportDatasetReleasePort.class)
    ReportDatasetReleasePort reportDatasetReleasePort(io.saasforge.metadatarelease.core.routing.RouteService routes,
            ReleaseInstallationRepository installations,ReleaseAdmissionService admissions,BiDatasetRepository datasets) {
        return new ReportDatasetReleaseAdapter(routes,installations,admissions,datasets);
    }

    @Bean
    @ConditionalOnMissingBean(ReleaseTransportPort.class)
    ReleaseTransportPort releaseTransportPort(ReleaseTargetCredentialAuthority authority, MetadataReleaseProperties properties) {
        return new HttpReleaseTransport(authority, properties.getConnectTimeout(), properties.getRequestTimeout(),
                properties.getMaxBundleBytes(), properties.isAllowLoopbackHttp());
    }

    @Bean
    @ConditionalOnMissingBean(ReleaseTargetRegistrationPort.class)
    ReleaseTargetRegistrationPort releaseTargetRegistrationPort(ReleaseTargetCredentialSlots slots,
            ReleaseTargetCredentialAuthority authority, CredentialBindingService bindingService,
            CredentialBindingRepository bindings, CredentialRepository credentials,
            ReleaseTransportPort transport, JdbcTemplate jdbc, PlatformTransactionManager manager,
            MetadataReleaseProperties properties, CredentialAdoptionReadiness readiness, Clock clock) {
        return new ManagedReleaseTargets(slots, authority, bindingService, bindings, credentials, transport,
                jdbc, manager, properties, readiness, clock);
    }

    @Bean
    @ConditionalOnBean(PlatformTransactionManager.class)
    @ConditionalOnMissingBean(ReleasePromotionService.class)
    ReleasePromotionService releasePromotionService(
            ReleaseBundleService bundles,
            ReleaseInstallationRepository installations,
            ReleasePromotionRepository promotions,
            ReleaseTransportPort transport,
            PlatformTransactionManager transactionManager,
            ReleaseTargetRegistrationPort registration,
            Environment environment
    ) {
        return new ReleasePromotionService(
                bundles, installations, promotions, transport,
                new TransactionTemplate(transactionManager), MetadataReleaseEnvironmentResolver.resolve(environment), registration);
    }

    @Bean
    @ConditionalOnMissingBean(ReleaseReferenceGuard.class)
    ReleaseReferenceGuard releaseReferenceGuard(
            List<ReleaseReferenceGuard.ReleaseReferencePort> references
    ) {
        return new ReleaseReferenceGuard(references);
    }

}
