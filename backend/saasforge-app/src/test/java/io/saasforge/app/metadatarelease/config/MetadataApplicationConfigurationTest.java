package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.BiDatasetApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.BiMetricApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangeReleaseServices;
import io.saasforge.app.metadatarelease.adapter.ReportApplicationContributor;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import io.saasforge.app.metadatachange.routing.MetadataRouteConfiguration;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.app.metadatarelease.adapter.SessionValidatedReleaseAuthorizationAdapter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetadataApplicationConfigurationTest {
    @Test
    void composesCompleteExchangeAndReportingContributorsWithTheCoordinator() {
        runner().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MetadataApplicationService.class)
                    .hasBean("exchangeQueryMetadataContributor").hasSingleBean(BiDatasetApplicationContributor.class)
                    .hasSingleBean(BiMetricApplicationContributor.class).hasSingleBean(ReportApplicationContributor.class)
                    .hasSingleBean(ReportReferenceAdmissionPort.class).hasSingleBean(RouteRegistry.class)
                    .hasSingleBean(RouteService.class);
            assertThat(context.getBean(LiveReleaseAuthorizationPort.class))
                    .isInstanceOf(SessionValidatedReleaseAuthorizationAdapter.class);
        });
    }
    @Test
    void missingNativeCapabilityBacksOffWithoutBreakingStartup() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataApplicationConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MetadataApplicationService.class));
    }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataReleaseRequesterConfiguration.class, MetadataRouteConfiguration.class, MetadataApplicationConfiguration.class, ReportingMetadataApplicationConfiguration.class, BiMetadataContributorConfiguration.class, MetadataReleaseJsonConfiguration.class, ExchangeContributorConfiguration.class))
                .withBean(ExchangeReleaseServices.class, () -> {
                    var services = mock(ExchangeReleaseServices.class);
                    org.mockito.Mockito.when(services.mapper()).thenReturn(new tools.jackson.databind.json.JsonMapper());
                    return services;
                })
                .withBean(io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter.class,
                        () -> mock(io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter.class))
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(tools.jackson.databind.ObjectMapper.class, tools.jackson.databind.ObjectMapper::new)
                .withBean(BiNativeApplicationService.class, () -> mock(BiNativeApplicationService.class))
                .withBean(BiMetadataReleaseService.class, () -> mock(BiMetadataReleaseService.class))
                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
                .withBean(ReportNativeApplicationService.class, () -> mock(ReportNativeApplicationService.class))
                .withBean(ReportMetadataReleaseService.class, () -> mock(ReportMetadataReleaseService.class))
                .withBean(ReportDefinitionRepository.class, () -> mock(ReportDefinitionRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportBiReadPort.class, () -> mock(ReportBiReadPort.class))
                .withBean(MetadataApplicationRepository.class, () -> mock(MetadataApplicationRepository.class))
                .withBean(ReleaseInstallationRepository.class, () -> mock(ReleaseInstallationRepository.class))
                .withBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class,
                        () -> mock(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class))

                .withBean(RouteStore.class, () -> mock(RouteStore.class))

                .withBean(AuthorizationPort.class, () -> (context, request) ->
                        PermissionDecision.denied("TEST_DENIED", "No route management grant"))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamAccessRepository.class, () -> mock(IamAccessRepository.class))
                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(DataSource.class, () -> mock(DataSource.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(Clock.class, Clock::systemUTC);
    }
}
