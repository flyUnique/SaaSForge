package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.asynctask.core.AsyncJobProgressService;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.config.MetadataReleaseRuntimeConfiguration;
import io.saasforge.app.metadatarelease.config.ReportingReleaseAccessConfiguration;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiReleaseAccessPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportPortableReferenceCodec;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetadataReleaseAdapterConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()

            .withConfiguration(AutoConfigurations.of(
                    MetadataReleaseAdapterConfiguration.class,
                    io.saasforge.app.metadatarelease.config.BiMetadataContributorConfiguration.class,
                    io.saasforge.app.metadatarelease.config.MetadataReleaseJsonConfiguration.class,
                    io.saasforge.app.metadatarelease.config.ExchangeContributorConfiguration.class,
                    ReportingReleaseAccessConfiguration.class,
                    MetadataReleaseRuntimeConfiguration.class))
            .withBean(io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService.class,
                    () -> mock(io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService.class))
            .withUserConfiguration(RequiredDependencies.class)
            .withBean(io.saasforge.reporting.application.port.ReportDefinitionRepository.class, () -> mock(io.saasforge.reporting.application.port.ReportDefinitionRepository.class))
            .withBean(io.saasforge.reporting.application.port.ReportVersionDependencyRepository.class, () -> mock(io.saasforge.reporting.application.port.ReportVersionDependencyRepository.class))
            .withBean(io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService.class, () -> mock(io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService.class))
            .withBean(io.saasforge.reporting.application.port.ReportBiReadPort.class, () -> mock(io.saasforge.reporting.application.port.ReportBiReadPort.class))
            .withBean(io.saasforge.reporting.domain.formula.ReportFunctionRegistry.class, io.saasforge.reporting.domain.formula.BuiltInReportFunctions::createRegistry)
            .withBean(io.saasforge.reporting.application.common.ReportAccessPolicy.class, io.saasforge.reporting.application.common.ReportAccessPolicy::new)
            .withBean(IamTenantRepository.class, () -> mock(IamTenantRepository.class))
            .withBean(io.saasforge.bi.application.release.BiNativeApplicationService.class,
                    () -> mock(io.saasforge.bi.application.release.BiNativeApplicationService.class))
            .withBean(io.saasforge.metadatarelease.core.ReleaseBundleService.class, () -> mock(io.saasforge.metadatarelease.core.ReleaseBundleService.class))
            .withBean(io.saasforge.metadatarelease.core.InstallationOwnerResolver.class, () -> mock(io.saasforge.metadatarelease.core.InstallationOwnerResolver.class))
            .withBean(io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class, () -> mock(io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class))
            .withBean(io.saasforge.metadatarelease.core.ReleaseAttachmentService.class, () -> mock(io.saasforge.metadatarelease.core.ReleaseAttachmentService.class))
            .withBean(io.saasforge.metadatarelease.core.InstallationPreparationCoordinator.class, () -> mock(io.saasforge.metadatarelease.core.InstallationPreparationCoordinator.class))
            .withBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class, () -> mock(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class))
            .withBean(io.saasforge.metadatarelease.port.PreparationExecutionPort.class, () -> mock(io.saasforge.metadatarelease.port.PreparationExecutionPort.class))
            .withBean(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, () -> mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class,org.mockito.Mockito.CALLS_REAL_METHODS))
            .withBean(MetadataReleaseInstallJobHandler.InstallationAccessResolver.class,
                    () -> mock(MetadataReleaseInstallJobHandler.InstallationAccessResolver.class))
            .withBean(ExchangePortableArtifactExporter.class, () -> mock(ExchangePortableArtifactExporter.class))
            .withBean(ExchangeReleaseServices.class, () -> {
                var services = mock(ExchangeReleaseServices.class);
                org.mockito.Mockito.when(services.mapper()).thenReturn(new tools.jackson.databind.json.JsonMapper());
                return services;
            });

    @Test
    void registersNativeBaselineAdapterWhenItsReadPortsAreAvailable() {
        contextRunner
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ReportNativeRouteAdapter.class);
                    assertThat(context).hasSingleBean(ReportRouteResource.class);
                });
    }

    @Test
    void registersReportMetadataContributorsAndBindingAwareAccessPorts() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PortableArtifactJson.class);
            assertThat(context).hasSingleBean(ExchangeReleaseAccessPort.class);
            assertThat(context).hasSingleBean(BiReleaseAccessPort.class);
            assertThat(context).hasSingleBean(ReportReleaseAccessPort.class);
            assertThat(context).hasSingleBean(ReleaseAdmissionService.class);
            assertThat(context).hasSingleBean(ReleasePreflightService.class);
            assertThat(context).hasSingleBean(ReleaseInstallationService.class);
            assertThat(context).hasSingleBean(MetadataReleaseInstallJobHandler.class);
            assertThat(context).hasBean("metadataReleaseReadyOutboxListener");
            assertThat(context).hasSingleBean(ReportFrontendCapabilityCatalog.class);
            assertThat(context).hasSingleBean(ReportReleaseObservationAdapter.class);
            assertThat(context).getBean("exchangeQueryMetadataContributor")
                    .isInstanceOf(MetadataContributor.class);
            assertThat(context).getBean("biDatasetMetadataContributor")
                    .isInstanceOf(MetadataContributor.class);
            assertThat(context).getBean("biMetricMetadataContributor")
                    .isInstanceOf(MetadataContributor.class);
            assertThat(context).getBean("reportVersionMetadataContributor")
                    .isInstanceOf(MetadataContributor.class);
        });
    }

    @Test
    void backsOffWhenReportingReleaseDependenciesAreUnavailable() {
        new ApplicationContextRunner()

                .withConfiguration(AutoConfigurations.of(
                        MetadataReleaseAdapterConfiguration.class,
                    io.saasforge.app.metadatarelease.config.BiMetadataContributorConfiguration.class,
                    io.saasforge.app.metadatarelease.config.MetadataReleaseJsonConfiguration.class,
                    io.saasforge.app.metadatarelease.config.ExchangeContributorConfiguration.class,
                        ReportingReleaseAccessConfiguration.class,
                        MetadataReleaseRuntimeConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(PortableArtifactJson.class);
                    assertThat(context).doesNotHaveBean(ReleaseInstallationService.class);
                    assertThat(context).doesNotHaveBean(MetadataContributor.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class RequiredDependencies {

        @Bean
        AsyncJobProgressService asyncJobProgressService() {
            return mock(AsyncJobProgressService.class);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new tools.jackson.databind.json.JsonMapper();
        }

        @Bean
        ExchangeInstallationService exchangeInstallationService() {
            return mock(ExchangeInstallationService.class);
        }

        @Bean
        EnvironmentBindingRepository environmentBindingRepository() {
            return mock(EnvironmentBindingRepository.class);
        }

        @Bean
        ReleaseInstallationRepository releaseInstallationRepository() {
            return mock(ReleaseInstallationRepository.class);
        }

        @Bean
        PlatformTransactionManager platformTransactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        IamAuthenticationService iamAuthenticationService() {
            return mock(IamAuthenticationService.class);
        }

        @Bean
        AppContextResolver appContextResolver() {
            return mock(AppContextResolver.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        EventPublisher eventPublisher() {
            return mock(EventPublisher.class);
        }

        @Bean
        ExchangeQueryRepository exchangeQueryRepository() {
            return mock(ExchangeQueryRepository.class);
        }

        @Bean
        ExchangeDataSourceRepository exchangeDataSourceRepository() {
            return mock(ExchangeDataSourceRepository.class);
        }

        @Bean
        DataSourceConfigurationRevisionService dataSourceConfigurationRevisionService() {
            return mock(DataSourceConfigurationRevisionService.class);
        }

        @Bean
        BiMetadataReleaseService biMetadataReleaseService() {
            return mock(BiMetadataReleaseService.class);
        }

        @Bean
        BiDatasetRepository biDatasetRepository() {
            return mock(BiDatasetRepository.class);
        }

        @Bean
        BiSemanticRepository biSemanticRepository() {
            return mock(BiSemanticRepository.class);
        }

        @Bean
        ReportMetadataReleaseService reportMetadataReleaseService() {
            return mock(ReportMetadataReleaseService.class);
        }

        @Bean
        ReportPortableReferenceCodec reportPortableReferenceCodec() {
            return mock(ReportPortableReferenceCodec.class);
        }

        @Bean
        ReportCanonicalJson reportCanonicalJson() {
            return new ReportCanonicalJson();
        }

        @Bean
        ReportRendererCatalog reportRendererCatalog() {
            return mock(ReportRendererCatalog.class);
        }

        @Bean
        ReportVersionRepository reportVersionRepository() {
            return mock(ReportVersionRepository.class);
        }

        @Bean
        DataSource dataSource() {
            return mock(DataSource.class);
        }

        @Bean
        ReportOperationsQueryService reportOperationsQueryService() {
            return mock(ReportOperationsQueryService.class);
        }
    }
}
